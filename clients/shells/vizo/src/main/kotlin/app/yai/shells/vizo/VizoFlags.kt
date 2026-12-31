/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

/** The countries of the radio by part of the world, and their flags (drawable-nodpi, from flag-icons, MIT: licenses/). */
enum class VizoRegion(val title: Int, private val list: String) {
    EUROPE(
        R.string.vizo_radio_europe,
        "DE AT CH FR IT ES PT NL BE LU GB IE DK SE NO FI IS PL CZ SK HU RO BG GR RS HR SI BA ME MK AL EE LV LT CY MT",
    ),
    EAST(
        R.string.vizo_radio_east,
        "UA BY MD KZ UZ GE AM AZ KG TJ RU",
    ),
    AMERICAS(
        R.string.vizo_radio_americas,
        "US CA MX BR AR CL CO PE UY VE CU DO EC",
    ),
    WORLD(
        R.string.vizo_radio_rest,
        "TR IL AE SA IN JP KR CN TW HK ID TH VN PH MY SG EG MA ZA NG KE AU NZ",
    );

    val codes: List<String> get() = list.split(' ')
}

/** The flag of an ISO 3166 code («DE»), or null for a country without a picture here. */
fun vizoFlag(code: String?): Int? = FLAGS[code?.uppercase()]

private val FLAGS: Map<String, Int> = mapOf(
    "DE" to R.drawable.vizo_flag_de, "AT" to R.drawable.vizo_flag_at, "CH" to R.drawable.vizo_flag_ch,
    "FR" to R.drawable.vizo_flag_fr, "IT" to R.drawable.vizo_flag_it, "ES" to R.drawable.vizo_flag_es,
    "PT" to R.drawable.vizo_flag_pt, "NL" to R.drawable.vizo_flag_nl, "BE" to R.drawable.vizo_flag_be,
    "LU" to R.drawable.vizo_flag_lu, "GB" to R.drawable.vizo_flag_gb, "IE" to R.drawable.vizo_flag_ie,
    "DK" to R.drawable.vizo_flag_dk, "SE" to R.drawable.vizo_flag_se, "NO" to R.drawable.vizo_flag_no,
    "FI" to R.drawable.vizo_flag_fi, "IS" to R.drawable.vizo_flag_is, "PL" to R.drawable.vizo_flag_pl,
    "CZ" to R.drawable.vizo_flag_cz, "SK" to R.drawable.vizo_flag_sk, "HU" to R.drawable.vizo_flag_hu,
    "RO" to R.drawable.vizo_flag_ro, "BG" to R.drawable.vizo_flag_bg, "GR" to R.drawable.vizo_flag_gr,
    "RS" to R.drawable.vizo_flag_rs, "HR" to R.drawable.vizo_flag_hr, "SI" to R.drawable.vizo_flag_si,
    "BA" to R.drawable.vizo_flag_ba, "ME" to R.drawable.vizo_flag_me, "MK" to R.drawable.vizo_flag_mk,
    "AL" to R.drawable.vizo_flag_al, "EE" to R.drawable.vizo_flag_ee, "LV" to R.drawable.vizo_flag_lv,
    "LT" to R.drawable.vizo_flag_lt, "CY" to R.drawable.vizo_flag_cy, "MT" to R.drawable.vizo_flag_mt,
    "UA" to R.drawable.vizo_flag_ua, "BY" to R.drawable.vizo_flag_by, "MD" to R.drawable.vizo_flag_md,
    "KZ" to R.drawable.vizo_flag_kz, "UZ" to R.drawable.vizo_flag_uz, "GE" to R.drawable.vizo_flag_ge,
    "AM" to R.drawable.vizo_flag_am, "AZ" to R.drawable.vizo_flag_az, "KG" to R.drawable.vizo_flag_kg,
    "TJ" to R.drawable.vizo_flag_tj, "RU" to R.drawable.vizo_flag_ru, "US" to R.drawable.vizo_flag_us,
    "CA" to R.drawable.vizo_flag_ca, "MX" to R.drawable.vizo_flag_mx, "BR" to R.drawable.vizo_flag_br,
    "AR" to R.drawable.vizo_flag_ar, "CL" to R.drawable.vizo_flag_cl, "CO" to R.drawable.vizo_flag_co,
    "PE" to R.drawable.vizo_flag_pe, "UY" to R.drawable.vizo_flag_uy, "VE" to R.drawable.vizo_flag_ve,
    "CU" to R.drawable.vizo_flag_cu, "DO" to R.drawable.vizo_flag_do, "EC" to R.drawable.vizo_flag_ec,
    "TR" to R.drawable.vizo_flag_tr, "IL" to R.drawable.vizo_flag_il, "AE" to R.drawable.vizo_flag_ae,
    "SA" to R.drawable.vizo_flag_sa, "IN" to R.drawable.vizo_flag_in, "JP" to R.drawable.vizo_flag_jp,
    "KR" to R.drawable.vizo_flag_kr, "CN" to R.drawable.vizo_flag_cn, "TW" to R.drawable.vizo_flag_tw,
    "HK" to R.drawable.vizo_flag_hk, "ID" to R.drawable.vizo_flag_id, "TH" to R.drawable.vizo_flag_th,
    "VN" to R.drawable.vizo_flag_vn, "PH" to R.drawable.vizo_flag_ph, "MY" to R.drawable.vizo_flag_my,
    "SG" to R.drawable.vizo_flag_sg, "EG" to R.drawable.vizo_flag_eg, "MA" to R.drawable.vizo_flag_ma,
    "ZA" to R.drawable.vizo_flag_za, "NG" to R.drawable.vizo_flag_ng, "KE" to R.drawable.vizo_flag_ke,
    "AU" to R.drawable.vizo_flag_au, "NZ" to R.drawable.vizo_flag_nz,
)
