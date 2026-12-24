"""Fixed reference data held in code (TECHNICAL_DESIGN §B3: no `districts` table)."""

from enum import StrEnum


class District(StrEnum):
    """Kerala's 14 districts. Values are the stored codes."""

    THIRUVANANTHAPURAM = "THIRUVANANTHAPURAM"
    KOLLAM = "KOLLAM"
    PATHANAMTHITTA = "PATHANAMTHITTA"
    ALAPPUZHA = "ALAPPUZHA"
    KOTTAYAM = "KOTTAYAM"
    IDUKKI = "IDUKKI"
    ERNAKULAM = "ERNAKULAM"
    THRISSUR = "THRISSUR"
    PALAKKAD = "PALAKKAD"
    MALAPPURAM = "MALAPPURAM"
    KOZHIKODE = "KOZHIKODE"
    WAYANAD = "WAYANAD"
    KANNUR = "KANNUR"
    KASARAGOD = "KASARAGOD"


DISTRICT_NAMES: dict[District, str] = {
    District.THIRUVANANTHAPURAM: "Thiruvananthapuram",
    District.KOLLAM: "Kollam",
    District.PATHANAMTHITTA: "Pathanamthitta",
    District.ALAPPUZHA: "Alappuzha",
    District.KOTTAYAM: "Kottayam",
    District.IDUKKI: "Idukki",
    District.ERNAKULAM: "Ernakulam",
    District.THRISSUR: "Thrissur",
    District.PALAKKAD: "Palakkad",
    District.MALAPPURAM: "Malappuram",
    District.KOZHIKODE: "Kozhikode",
    District.WAYANAD: "Wayanad",
    District.KANNUR: "Kannur",
    District.KASARAGOD: "Kasaragod",
}
