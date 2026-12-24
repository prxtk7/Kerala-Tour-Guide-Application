"""``rate_limit_counters``: fixed-window request counters (TECHNICAL_DESIGN §B4.11, §C2.6).

Operational state, not product data. One row per (scope, subject, window). Subjects are
HMAC-SHA256 digests keyed with ``RATE_LIMIT_HMAC_KEY``; no raw email address, IP
address or token is ever stored. Times are integer Unix seconds (UTC), which keeps
window arithmetic identical on SQLite and PostgreSQL.
"""

from sqlalchemy import CHAR, BigInteger, CheckConstraint, Index, Integer, String
from sqlalchemy.orm import Mapped, mapped_column

from app.db.base import Base


class RateLimitCounter(Base):
    __tablename__ = "rate_limit_counters"
    __table_args__ = (
        CheckConstraint("count >= 1", name="count_positive"),
        CheckConstraint("window_end > window_start", name="window_order"),
        # Expired-window cleanup: DELETE ... WHERE window_end <= :now
        Index(None, "window_end"),
    )

    # Composite primary key = the counter key; its unique index serves the upsert.
    scope: Mapped[str] = mapped_column(String(40), primary_key=True)
    subject_hmac: Mapped[str] = mapped_column(CHAR(64), primary_key=True)
    window_start: Mapped[int] = mapped_column(BigInteger, primary_key=True, autoincrement=False)
    window_end: Mapped[int] = mapped_column(BigInteger)
    count: Mapped[int] = mapped_column(Integer)
