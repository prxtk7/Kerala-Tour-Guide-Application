r"""Delete expired rate-limit windows.

Usage (from ``backend/``)::

    .venv\Scripts\python -m app.cli.cleanup_rate_limits

Safe to run at any time and from a scheduler (e.g. hourly): only windows whose
``window_end`` has passed are deleted, and expired windows never affect limiting.
Needs database settings only (no application secrets).
"""

import sys
import time

from app.core.config import ConfigurationError, load_database_settings
from app.db.session import create_db_engine
from app.services.rate_limit import DatabaseRateLimitStore


def main() -> int:
    try:
        settings = load_database_settings()
    except ConfigurationError as exc:
        print(exc, file=sys.stderr)
        return 2
    engine = create_db_engine(settings.database_url)
    try:
        deleted = DatabaseRateLimitStore(engine).cleanup(int(time.time()))
    finally:
        engine.dispose()
    print(f"Deleted {deleted} expired rate-limit window(s).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
