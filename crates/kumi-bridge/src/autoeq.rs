// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
use kumi_icd::{EQ_MAX_BANDS, EqBand, EqProfile, FilterKind};

pub fn parse_parametric_eq(text: &str, auto_preamp: bool) -> Result<EqProfile, String> {
    let mut preamp_centi_db: i16 = 0;
    let mut saw_preamp = false;
    let mut bands = heapless::Vec::<EqBand, EQ_MAX_BANDS>::new();

    let cleaned = text.strip_prefix('\u{feff}').unwrap_or(text);
    for (idx, raw_line) in cleaned.lines().enumerate() {
        let line = raw_line.split('#').next().unwrap_or("").trim();
        if line.is_empty() {
            continue;
        }
        if let Some(rest) = strip_prefix_ascii_ci(line, "Preamp:") {
            let db = parse_db_token(rest).ok_or_else(|| format!("line {}: invalid Preamp value", idx + 1))?;
            let centi = (db * 100.0).round();
            if !(f64::from(EqProfile::MIN_PREAMP_CENTI_DB)..=0.0).contains(&centi) {
                return Err(format!("line {}: Preamp must be in -24..0 dB", idx + 1));
            }
            preamp_centi_db = centi as i16;
            saw_preamp = true;
            continue;
        }
        if let Some(rest) = strip_prefix_ascii_ci(line, "Filter") {
            let Some((_, body)) = rest.split_once(':') else {
                continue;
            };
            let tokens: Vec<&str> = body.split_whitespace().collect();
            if tokens.len() < 2 || !tokens[0].eq_ignore_ascii_case("ON") {
                continue;
            }
            let kind = match tokens[1].to_ascii_uppercase().as_str() {
                "PK" | "PEQ" => FilterKind::Peak,
                "LS" | "LSC" | "LSQ" => FilterKind::LowShelf,
                "HS" | "HSC" | "HSQ" => FilterKind::HighShelf,
                "LP" | "LPQ" => FilterKind::LowPass,
                "HP" | "HPQ" => FilterKind::HighPass,
                "AP" | "APQ" => FilterKind::AllPass,
                "NO" | "NONE" => continue,
                other => return Err(format!("line {}: unsupported filter type {other}", idx + 1)),
            };
            let mut fc: Option<f64> = None;
            let mut gain: f64 = 0.0;
            let mut q: f64 = 0.707;
            let mut i = 2;
            while i < tokens.len() {
                let key = tokens[i].to_ascii_uppercase();
                if key == "FC" && i + 1 < tokens.len() {
                    let raw_fc = strip_suffix_ascii_ci(tokens[i + 1], "hz").unwrap_or(tokens[i + 1]);
                    fc = raw_fc.parse::<f64>().ok();
                    i += 2;
                    if i < tokens.len() && tokens[i].eq_ignore_ascii_case("HZ") {
                        i += 1;
                    }
                } else if key == "GAIN" && i + 1 < tokens.len() {
                    let raw_gain = strip_suffix_ascii_ci(tokens[i + 1], "db").unwrap_or(tokens[i + 1]);
                    gain = raw_gain.parse::<f64>().map_err(|_| format!("line {}: invalid Gain", idx + 1))?;
                    i += 2;
                    if i < tokens.len() && tokens[i].eq_ignore_ascii_case("DB") {
                        i += 1;
                    }
                } else if key == "Q" && i + 1 < tokens.len() {
                    q = tokens[i + 1].parse::<f64>().map_err(|_| format!("line {}: invalid Q", idx + 1))?;
                    i += 2;
                } else {
                    i += 1;
                }
            }
            let freq = fc.ok_or_else(|| format!("line {}: missing Fc", idx + 1))?.round();
            if !(10.0..=40_000.0).contains(&freq) {
                return Err(format!("line {}: Fc out of range (10..40000 Hz)", idx + 1));
            }
            let q_milli = (q * 1_000.0).round();
            if !(f64::from(EqBand::MIN_Q_MILLI)..=f64::from(EqBand::MAX_Q_MILLI)).contains(&q_milli) {
                return Err(format!("line {}: Q out of range (0.1..20.0)", idx + 1));
            }
            let gain_centi = (gain * 100.0).round();
            if !(f64::from(-EqBand::MAX_GAIN_CENTI_DB)..=f64::from(EqBand::MAX_GAIN_CENTI_DB)).contains(&gain_centi) {
                return Err(format!("line {}: Gain out of range (-18..18 dB)", idx + 1));
            }
            let band = EqBand { kind, frequency_hz: freq as u32, q_milli: q_milli as u16, gain_centi_db: gain_centi as i16 };
            if !band.is_valid() {
                return Err(format!("line {}: invalid EQ band parameters", idx + 1));
            }
            bands.push(band).map_err(|_| format!("at most {EQ_MAX_BANDS} active bands are supported"))?;
        }
    }

    if bands.is_empty() && !saw_preamp {
        return Err("no Preamp or active Filter lines found".into());
    }
    let mut profile = EqProfile { preamp_centi_db, bands };
    if (auto_preamp || !saw_preamp)
        && let Ok(computed) = kumi_dsp::auto_preamp_centi_db(&profile, 48_000)
    {
        profile.preamp_centi_db = computed.clamp(EqProfile::MIN_PREAMP_CENTI_DB, 0);
    }
    Ok(profile)
}

pub fn format_parametric_eq(profile: &EqProfile) -> String {
    let mut out = String::new();
    out.push_str(&format!("Preamp: {:.2} dB\n", f64::from(profile.preamp_centi_db) / 100.0));
    for (idx, band) in profile.bands.iter().enumerate() {
        let code = match band.kind {
            FilterKind::Peak => "PK",
            FilterKind::LowShelf => "LSC",
            FilterKind::HighShelf => "HSC",
            FilterKind::LowPass => "LP",
            FilterKind::HighPass => "HP",
            FilterKind::AllPass => "AP",
        };
        out.push_str(&format!(
            "Filter {}: ON {} Fc {} Hz Gain {:.2} dB Q {:.3}\n",
            idx + 1,
            code,
            band.frequency_hz,
            f64::from(band.gain_centi_db) / 100.0,
            f64::from(band.q_milli) / 1_000.0,
        ));
    }
    out
}

fn strip_prefix_ascii_ci<'a>(line: &'a str, prefix: &str) -> Option<&'a str> {
    let head = line.get(..prefix.len())?;
    if head.eq_ignore_ascii_case(prefix) { line.get(prefix.len()..) } else { None }
}

fn strip_suffix_ascii_ci<'a>(token: &'a str, suffix: &str) -> Option<&'a str> {
    let split = token.len().checked_sub(suffix.len())?;
    let tail = token.get(split..)?;
    if tail.eq_ignore_ascii_case(suffix) { token.get(..split) } else { None }
}

fn parse_db_token(rest: &str) -> Option<f64> {
    let token = rest.split_whitespace().next()?;
    let trimmed = strip_suffix_ascii_ci(token, "db").unwrap_or(token);
    trimmed.parse::<f64>().ok().filter(|v| v.is_finite())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_and_exports_autoeq_parametric_text() {
        let text = "\
Preamp: -6.2 dB
Filter 1: ON LSC Fc 105 Hz Gain 4.5 dB Q 0.71
Filter 2: ON PK Fc 1850 Hz Gain -3.2 dB Q 2.40
Filter 3: OFF PK Fc 5000 Hz Gain 5.0 dB Q 1.00
Filter 4: ON HSC Fc 10000 Hz Gain 2.0 dB Q 0.707
";
        let profile = parse_parametric_eq(text, false).unwrap();
        assert_eq!(profile.preamp_centi_db, -620);
        assert_eq!(profile.bands.len(), 3);
        assert_eq!(profile.bands[0].kind, FilterKind::LowShelf);
        assert_eq!(profile.bands[0].frequency_hz, 105);
        assert_eq!(profile.bands[0].gain_centi_db, 450);
        assert_eq!(profile.bands[1].kind, FilterKind::Peak);
        assert_eq!(profile.bands[1].gain_centi_db, -320);
        assert_eq!(profile.bands[2].kind, FilterKind::HighShelf);

        let auto = parse_parametric_eq(text, true).unwrap();
        assert!(auto.preamp_centi_db <= -400);

        let exported = format_parametric_eq(&profile);
        let roundtrip = parse_parametric_eq(&exported, false).unwrap();
        assert_eq!(roundtrip, profile);
    }
}
