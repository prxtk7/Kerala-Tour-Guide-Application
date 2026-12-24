"""Rate-limited authentication flows (TECHNICAL_DESIGN §C2.6, §C4).

Wraps the auth service with the approved limits. Login sequence:

1. IP scopes, all attempts (15 min, daily) — route dependency, before anything else.
2. **Acquire one Argon2 slot** (``password_hashing_slot``) and hold it to the end. If
   none frees up within the wait: ``503 SERVICE_BUSY``; no failure counter is touched
   and no password is verified.
3. IP+account and account failure scopes — **consumed** (atomic upsert) before Argon2.
   Each attempt is provisionally a failure; concurrent attempts receive distinct
   counts, so at most ``limit`` attempts per window reach verification.
4. Credentials verified (Argon2; read-only). Wrong credentials keep the counts.
5. Correct credentials: failure counters for the account and IP+account are cleared
   **before** any session exists. If clearing fails: ``503``, no session.
6. Session created (refresh token + optional hash upgrade) and committed.

Every counter update commits in its own transaction (``RateLimitStore``), independent of
the request session. Unknown and syntactically invalid emails follow the same path and
are keyed by the same canonicalisation as registration, so rate-limit behaviour never
reveals whether an account exists.
"""

from sqlalchemy.orm import Session

from app.core.config import Settings
from app.core.email import canonical_email, email_rate_limit_key
from app.core.security import password_hashing_slot
from app.db.models import User
from app.services import auth as auth_service
from app.services.rate_limit import ACCOUNT, IP, IP_ACCOUNT, REFRESH_TOKEN, Policy, RateLimiter


def _ip_account(ip: str, account_key: str) -> str:
    return f"{ip}\x00{account_key}"


def limit_login_ip(limiter: RateLimiter, policy: Policy, ip: str) -> None:
    limiter.hit(policy.login_ip_short, IP, ip)
    limiter.hit(policy.login_ip_daily, IP, ip)


def login(
    limiter: RateLimiter,
    policy: Policy,
    session: Session,
    settings: Settings,
    *,
    ip: str,
    raw_email: str,
    password: str,
) -> tuple[User, auth_service.TokenPair]:
    """Steps 2-6 of the login sequence. Call ``limit_login_ip`` first."""
    account_key = email_rate_limit_key(raw_email)
    ip_account = _ip_account(ip, account_key)

    with password_hashing_slot():  # step 2: SERVICE_BUSY here leaves every counter untouched
        limiter.hit(policy.login_ip_account_failures, IP_ACCOUNT, ip_account)
        limiter.hit(policy.login_account_failures_short, ACCOUNT, account_key)
        limiter.hit(policy.login_account_failures_daily, ACCOUNT, account_key)

        user = auth_service.verify_credentials(
            session, email=canonical_email(raw_email), password=password
        )

        limiter.reset(
            (policy.login_account_failures_short, policy.login_account_failures_daily),
            ACCOUNT,
            account_key,
        )
        limiter.reset((policy.login_ip_account_failures,), IP_ACCOUNT, ip_account)

        tokens = auth_service.start_session(session, settings, user, password)
    return user, tokens


def limit_register_ip(limiter: RateLimiter, policy: Policy, ip: str) -> None:
    limiter.hit(policy.register_ip_hourly, IP, ip)
    limiter.hit(policy.register_ip_daily, IP, ip)


def limit_refresh_ip(limiter: RateLimiter, policy: Policy, ip: str) -> None:
    limiter.hit(policy.refresh_ip, IP, ip)


def limit_refresh_token(limiter: RateLimiter, policy: Policy, raw_token: str) -> None:
    limiter.hit(policy.refresh_token, REFRESH_TOKEN, raw_token)


def limit_logout_ip(limiter: RateLimiter, policy: Policy, ip: str) -> None:
    limiter.hit(policy.logout_ip, IP, ip)
