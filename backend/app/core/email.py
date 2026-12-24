"""The single email canonicalisation used by registration, login and rate limiting.

Canonical form = email-validator's normalised address (Unicode NFC local part,
internationalised domains converted from Punycode to Unicode, domain lower-cased),
then lower-cased as a whole and re-normalised to NFC. The database CHECK
``email = lower(email)`` and the unique constraint therefore see one form for every
spelling of the same address (TECHNICAL_DESIGN §B4.1).
"""

import unicodedata

from email_validator import EmailNotValidError, validate_email

MAX_EMAIL_LENGTH = 254  # users.email VARCHAR(254)
_MAX_RAW_LENGTH = 320  # generous input bound before validation


def canonical_email(raw: str) -> str | None:
    """Canonical address, or ``None`` if ``raw`` is not a syntactically valid email.

    No DNS lookups are performed (``check_deliverability=False``).
    """
    candidate = raw.strip()
    if not candidate or len(candidate) > _MAX_RAW_LENGTH:
        return None
    try:
        normalized = validate_email(candidate, check_deliverability=False).normalized
    except EmailNotValidError:
        return None
    result = unicodedata.normalize("NFC", normalized.lower())
    return result if len(result) <= MAX_EMAIL_LENGTH else None


def email_rate_limit_key(raw: str) -> str:
    """Identifier for per-account rate limits.

    Valid addresses use the canonical form, so every spelling of one account shares a
    counter. Invalid input still gets a stable key (trimmed, NFC, lower-cased) so it is
    rate-limited exactly like a valid but unknown address.
    """
    canonical = canonical_email(raw)
    if canonical is not None:
        return canonical
    return unicodedata.normalize("NFC", raw.strip().lower())
