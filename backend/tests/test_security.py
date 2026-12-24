"""Security primitives: Argon2id hashing and JWT validation, independent of the API."""

import base64
import hashlib
import json
from datetime import UTC, datetime, timedelta

import jwt
import pytest
from argon2 import PasswordHasher

from app.core import security
from app.core.security import (
    AccessTokenExpired,
    AccessTokenInvalid,
    create_access_token,
    decode_access_token,
    hash_password,
    hash_refresh_token,
    password_needs_rehash,
    verify_password,
)
from tests.conftest import TEST_JWT_SECRET

NOW = datetime.now(UTC)


def _token(**claims: object) -> str:
    payload: dict[str, object] = {
        "sub": "7",
        "iat": int(NOW.timestamp()),
        "exp": int((NOW + timedelta(minutes=30)).timestamp()),
        "ver": 0,
        "type": "access",
    }
    payload.update(claims)
    return jwt.encode({k: v for k, v in payload.items() if v is not None}, TEST_JWT_SECRET, algorithm="HS256")


# --------------------------------------------------------------------------- passwords


def test_production_hasher_is_argon2id_with_rfc9106_low_memory_parameters() -> None:
    # The module default (tests swap in cheap parameters via an autouse fixture).
    encoded = PasswordHasher().hash("correct horse battery staple")
    assert encoded.startswith("$argon2id$v=19$m=65536,t=3,p=4$")
    assert security.PASSWORD_HASHER is not None


def test_hash_is_salted_and_never_contains_the_password() -> None:
    first, second = hash_password("same password!"), hash_password("same password!")
    assert first != second  # unique salt per hash
    assert "same password!" not in first
    assert first.startswith("$argon2id$")


def test_verify_password_accepts_only_the_exact_password() -> None:
    encoded = hash_password("Correct-Passphrase-1")
    assert verify_password(encoded, "Correct-Passphrase-1") is True
    for wrong in ("correct-passphrase-1", "Correct-Passphrase-1 ", "", "Correct-Passphrase-2"):
        assert verify_password(encoded, wrong) is False


def test_verify_password_handles_corrupt_hash_without_raising() -> None:
    assert verify_password("not-a-hash", "anything") is False
    assert verify_password("$argon2id$v=19$m=1,t=1,p=1$broken", "anything") is False


def test_hashes_with_outdated_parameters_need_rehash() -> None:
    old = PasswordHasher(time_cost=2, memory_cost=512, parallelism=1).hash("pw-for-rehash")
    assert password_needs_rehash(old) is True
    assert password_needs_rehash(hash_password("pw-for-rehash")) is False


def test_refresh_token_hash_is_sha256_hex() -> None:
    assert hash_refresh_token("abc") == hashlib.sha256(b"abc").hexdigest()
    assert len(hash_refresh_token("abc")) == 64


# --------------------------------------------------------------------------- access tokens


def test_valid_token_round_trip_and_header() -> None:
    token = create_access_token(
        user_id=42, token_version=3, secret=TEST_JWT_SECRET, ttl=timedelta(minutes=30), now=NOW
    )
    assert jwt.get_unverified_header(token)["alg"] == "HS256"
    claims = decode_access_token(token, secret=TEST_JWT_SECRET)
    assert (claims.user_id, claims.token_version) == (42, 3)
    payload = jwt.decode(token, TEST_JWT_SECRET, algorithms=["HS256"])
    assert set(payload) == {"sub", "iat", "exp", "ver", "type"}
    assert payload["exp"] - payload["iat"] == 1800


def test_expired_token_is_reported_as_expired() -> None:
    token = _token(iat=int((NOW - timedelta(hours=2)).timestamp()), exp=int((NOW - timedelta(hours=1)).timestamp()))
    with pytest.raises(AccessTokenExpired):
        decode_access_token(token, secret=TEST_JWT_SECRET)


def test_wrong_signing_key_is_rejected() -> None:
    forged = jwt.encode(jwt.decode(_token(), TEST_JWT_SECRET, algorithms=["HS256"]), "x" * 48, algorithm="HS256")
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(forged, secret=TEST_JWT_SECRET)


def test_tampered_payload_is_rejected() -> None:
    header, payload, signature = _token().split(".")
    claims = json.loads(base64.urlsafe_b64decode(payload + "=="))
    claims["sub"] = "1"  # privilege change without re-signing
    forged_payload = base64.urlsafe_b64encode(json.dumps(claims).encode()).rstrip(b"=").decode()
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(f"{header}.{forged_payload}.{signature}", secret=TEST_JWT_SECRET)


@pytest.mark.parametrize("algorithm", ["HS384", "HS512"])
def test_other_algorithms_are_rejected_even_with_the_right_key(algorithm: str) -> None:
    payload = jwt.decode(_token(), TEST_JWT_SECRET, algorithms=["HS256"])
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(jwt.encode(payload, TEST_JWT_SECRET, algorithm=algorithm), secret=TEST_JWT_SECRET)


def test_unsigned_alg_none_token_is_rejected() -> None:
    payload = jwt.decode(_token(), TEST_JWT_SECRET, algorithms=["HS256"])
    unsigned = jwt.encode(payload, None, algorithm="none")  # type: ignore[arg-type]
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(unsigned, secret=TEST_JWT_SECRET)


@pytest.mark.parametrize("missing", ["sub", "iat", "exp", "ver", "type"])
def test_each_required_claim_is_enforced(missing: str) -> None:
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(_token(**{missing: None}), secret=TEST_JWT_SECRET)


@pytest.mark.parametrize(
    "claims",
    [
        {"type": "refresh"},
        {"sub": "abc"},
        {"sub": "-1"},
        {"sub": 7},
        {"sub": "٣"},  # non-ASCII digit
        {"ver": "0"},
        {"ver": True},
        {"ver": -1},
        {"iat": int((NOW + timedelta(hours=1)).timestamp())},  # issued in the future
    ],
)
def test_malformed_claims_are_rejected(claims: dict[str, object]) -> None:
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(_token(**claims), secret=TEST_JWT_SECRET)


@pytest.mark.parametrize("garbage", ["", "abc", "a.b.c", "eyJhbGciOiJIUzI1NiJ9..", "x" * 2000])
def test_garbage_tokens_are_rejected(garbage: str) -> None:
    with pytest.raises(AccessTokenInvalid):
        decode_access_token(garbage, secret=TEST_JWT_SECRET)
