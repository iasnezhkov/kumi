// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use kumi_icd::OversamplingMode;

use crate::{mul_add, quantize, soft_limit};

const STAGE1_SOFT47: [f32; 12] = [
    0.631_821_9,
    -0.198_217_13,
    0.105_209_57,
    -0.062_312_3,
    0.037_493_76,
    -0.021_986_1,
    0.012_220_09,
    -0.006_269_68,
    0.002_870_14,
    -0.001_108_14,
    0.000_318_4,
    -0.000_040_52,
];

const STAGE1_SHARP63: [f32; 16] = [
    0.633_812_5,
    -0.203_922_57,
    0.113_942_4,
    -0.073_062_2,
    0.049_108_39,
    -0.033_360_39,
    0.022_456_72,
    -0.014_780_91,
    0.009_407_87,
    -0.005_727_02,
    0.003_291_69,
    -0.001_755_74,
    0.000_846_46,
    -0.000_351_94,
    0.000_113_51,
    -0.000_018_78,
];

const STAGE2_23: [f32; 6] = [0.615_892_46, -0.156_848_24, 0.053_398_82, -0.014_908_57, 0.002_550_24, -0.000_084_71];

const STAGE1_LEN: usize = 32;
const STAGE1_MASK: usize = STAGE1_LEN - 1;
const STAGE2_LEN: usize = 16;
const STAGE2_MASK: usize = STAGE2_LEN - 1;
pub const MAX_OVERSAMPLE_CHUNK: usize = 32;

#[derive(Clone, Copy, Debug)]
pub struct Oversampler {
    mode: OversamplingMode,
    effective_factor: usize,
    stage1: [[f32; 2]; STAGE1_LEN],
    stage2: [[f32; 2]; STAGE2_LEN],
    pos1: usize,
    pos2: usize,
}

impl Default for Oversampler {
    fn default() -> Self {
        Self::new()
    }
}

impl Oversampler {
    pub const fn new() -> Self {
        Self {
            mode: OversamplingMode::Off,
            effective_factor: 1,
            stage1: [[0.0; 2]; STAGE1_LEN],
            stage2: [[0.0; 2]; STAGE2_LEN],
            pos1: 0,
            pos2: 0,
        }
    }

    pub const fn effective_factor_for(mode: OversamplingMode, host_rate: u32) -> usize {
        match mode {
            OversamplingMode::Off => 1,
            OversamplingMode::X2Soft => {
                if host_rate <= 96_000 {
                    2
                } else {
                    1
                }
            }
            OversamplingMode::X4Soft | OversamplingMode::X4Sharp => {
                if host_rate <= 48_000 {
                    4
                } else if host_rate <= 96_000 {
                    2
                } else {
                    1
                }
            }
        }
    }

    pub fn configure(&mut self, mode: OversamplingMode, host_rate: u32) {
        let factor = Self::effective_factor_for(mode, host_rate);
        if self.mode != mode || self.effective_factor != factor {
            self.mode = mode;
            self.effective_factor = factor;
            self.reset();
        }
    }

    pub fn reset(&mut self) {
        self.stage1 = [[0.0; 2]; STAGE1_LEN];
        self.stage2 = [[0.0; 2]; STAGE2_LEN];
        self.pos1 = 0;
        self.pos2 = 0;
    }

    pub const fn factor(&self) -> usize {
        self.effective_factor
    }

    pub const fn is_active(&self) -> bool {
        self.effective_factor > 1
    }

    #[cfg_attr(target_arch = "riscv32", unsafe(link_section = ".text.hot"))]
    #[inline(always)]
    fn push_stage1(&mut self, sample: [f32; 2], sharp: bool) -> [[f32; 2]; 2] {
        let pos = self.pos1;
        self.stage1[pos] = sample;
        self.pos1 = (pos + 1) & STAGE1_MASK;
        let (coeffs, half): (&[f32], usize) = if sharp { (&STAGE1_SHARP63, 16) } else { (&STAGE1_SOFT47, 12) };
        let mut even_l = 0.0f32;
        let mut even_r = 0.0f32;
        let base_hi = pos.wrapping_sub(half - 1);
        let base_lo = pos.wrapping_sub(half);
        for (k, &c) in coeffs.iter().enumerate() {
            let a = self.stage1[base_hi.wrapping_add(k) & STAGE1_MASK];
            let b = self.stage1[base_lo.wrapping_sub(k) & STAGE1_MASK];
            even_l = mul_add(c, a[0] + b[0], even_l);
            even_r = mul_add(c, a[1] + b[1], even_r);
        }
        let odd = self.stage1[base_hi & STAGE1_MASK];
        [[even_l, even_r], odd]
    }

    #[cfg_attr(target_arch = "riscv32", unsafe(link_section = ".text.hot"))]
    #[inline(always)]
    fn push_stage2(&mut self, sample: [f32; 2]) -> [[f32; 2]; 2] {
        let pos = self.pos2;
        self.stage2[pos] = sample;
        self.pos2 = (pos + 1) & STAGE2_MASK;
        let mut even_l = 0.0f32;
        let mut even_r = 0.0f32;
        let base_hi = pos.wrapping_sub(5);
        let base_lo = pos.wrapping_sub(6);
        for (k, &c) in STAGE2_23.iter().enumerate() {
            let a = self.stage2[base_hi.wrapping_add(k) & STAGE2_MASK];
            let b = self.stage2[base_lo.wrapping_sub(k) & STAGE2_MASK];
            even_l = mul_add(c, a[0] + b[0], even_l);
            even_r = mul_add(c, a[1] + b[1], even_r);
        }
        let odd = self.stage2[base_hi & STAGE2_MASK];
        [[even_l, even_r], odd]
    }

    #[cfg_attr(target_arch = "riscv32", unsafe(link_section = ".text.hot"))]
    pub fn process_f32(&mut self, input: &[[f32; 2]], output: &mut [[f32; 2]]) -> usize {
        let factor = self.effective_factor;
        let frames = input.len().min(output.len() / factor);
        match factor {
            1 => {
                output[..frames].copy_from_slice(&input[..frames]);
                frames
            }
            2 => {
                let sharp = matches!(self.mode, OversamplingMode::X4Sharp);
                for (i, &sample) in input[..frames].iter().enumerate() {
                    let pair = self.push_stage1(sample, sharp);
                    output[i * 2] = pair[0];
                    output[i * 2 + 1] = pair[1];
                }
                frames * 2
            }
            4 => {
                let sharp = matches!(self.mode, OversamplingMode::X4Sharp);
                for (i, &sample) in input[..frames].iter().enumerate() {
                    let pair1 = self.push_stage1(sample, sharp);
                    let q0 = self.push_stage2(pair1[0]);
                    let q1 = self.push_stage2(pair1[1]);
                    let base = i * 4;
                    output[base] = q0[0];
                    output[base + 1] = q0[1];
                    output[base + 2] = q1[0];
                    output[base + 3] = q1[1];
                }
                frames * 4
            }
            _ => 0,
        }
    }

    #[cfg_attr(target_arch = "riscv32", unsafe(link_section = ".text.hot"))]
    pub fn process_i32_to_i32(&mut self, input: &[i32], output: &mut [i32], limit: bool, clipped: &mut u32) -> usize {
        const SCALE: f32 = 2_147_483_648.0;
        const INV_SCALE: f32 = 1.0 / SCALE;
        let factor = self.effective_factor;
        let in_frames = (input.len() / 2).min((output.len() / 2) / factor);
        let sharp = matches!(self.mode, OversamplingMode::X4Sharp);
        let mut out_idx = 0usize;
        for frame in input[..in_frames * 2].chunks_exact(2) {
            let sample = [frame[0] as f32 * INV_SCALE, frame[1] as f32 * INV_SCALE];
            match factor {
                1 => {
                    output[out_idx] = frame[0];
                    output[out_idx + 1] = frame[1];
                    out_idx += 2;
                }
                2 => {
                    for s in self.push_stage1(sample, sharp) {
                        let l = if limit { soft_limit(s[0]) } else { s[0] };
                        let r = if limit { soft_limit(s[1]) } else { s[1] };
                        output[out_idx] = quantize(l, SCALE, clipped);
                        output[out_idx + 1] = quantize(r, SCALE, clipped);
                        out_idx += 2;
                    }
                }
                4 => {
                    for s1 in self.push_stage1(sample, sharp) {
                        for s2 in self.push_stage2(s1) {
                            let l = if limit { soft_limit(s2[0]) } else { s2[0] };
                            let r = if limit { soft_limit(s2[1]) } else { s2[1] };
                            output[out_idx] = quantize(l, SCALE, clipped);
                            output[out_idx + 1] = quantize(r, SCALE, clipped);
                            out_idx += 2;
                        }
                    }
                }
                _ => {}
            }
        }
        out_idx / 2
    }
}
