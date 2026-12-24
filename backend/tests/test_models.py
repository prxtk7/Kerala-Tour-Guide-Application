"""ORM models against the migrated schema: relationships, constraints, cascades, ownership.

All values are synthetic test placeholders, not destination data.
"""

from datetime import UTC, date, datetime, time, timedelta

import pytest
from sqlalchemy import Engine, func, select, text
from sqlalchemy.exc import IntegrityError, StatementError
from sqlalchemy.orm import Session

from app.db.models import (
    Category,
    Destination,
    DestinationOpeningHours,
    Itinerary,
    ItineraryDay,
    ItineraryStop,
    RefreshToken,
    User,
)
from app.db.models.enums import (
    FeasibilityStatus,
    OpeningHoursStatus,
    Pace,
    StopPriority,
    StopStatus,
    TripStyle,
)
from app.db.session import create_session_factory
from app.reference import District

# --------------------------------------------------------------------------- helpers


def make_user(session: Session, email: str = "a@example.test") -> User:
    user = User(email=email, password_hash="not-a-real-hash", display_name="Test User")
    session.add(user)
    session.flush()
    return user


def make_category(session: Session, code: str = "TEST_CATEGORY") -> Category:
    category = Category(code=code, name="Test category", default_visit_minutes=60)
    session.add(category)
    session.flush()
    return category


def make_destination(session: Session, category: Category, slug: str = "test-place-a") -> Destination:
    destination = Destination(
        slug=slug,
        name="Test Place",
        short_description="Synthetic test record.",
        district=District.ERNAKULAM,
        primary_category=category,
        categories=[category],
        latitude=10.0,
        longitude=76.0,
        source_name="Test fixture",
        # Derived keys (§B7.1); normally written by the importer.
        name_key="test place",
        search_text="test place synthetic test record",
    )
    session.add(destination)
    session.flush()
    return destination


def make_itinerary(session: Session, user: User, title: str = "Test trip") -> Itinerary:
    itinerary = Itinerary(
        user=user,
        title=title,
        start_date=date(2027, 1, 12),
        end_date=date(2027, 1, 13),
        start_location_label="Test start",
        start_latitude=10.0,
        start_longitude=76.0,
        trip_style=TripStyle.TOURING,
        pace=Pace.MODERATE,
        feasibility_status=FeasibilityStatus.FEASIBLE,
        algorithm_version="regret2-ls-1.0+00000000",
    )
    session.add(itinerary)
    session.flush()
    return itinerary


def make_day(session: Session, itinerary: Itinerary, number: int = 1) -> ItineraryDay:
    day = ItineraryDay(
        itinerary=itinerary,
        day_number=number,
        date=itinerary.start_date + timedelta(days=number - 1),
        day_start_time=time(8, 0),
        day_end_time=time(19, 0),
    )
    session.add(day)
    session.flush()
    return day


def scheduled_stop(
    itinerary: Itinerary, day: ItineraryDay, destination: Destination, sequence: int = 1
) -> ItineraryStop:
    return ItineraryStop(
        itinerary=itinerary,
        day=day,
        destination=destination,
        priority=StopPriority.HIGH,
        status=StopStatus.SCHEDULED,
        sequence_number=sequence,
        arrival_time=time(9, 0),
        visit_start_time=time(9, 0),
        departure_time=time(10, 30),
        wait_minutes=0,
        visit_minutes=90,
    )


def count(session: Session, table: str) -> int:
    return session.execute(text(f"SELECT COUNT(*) FROM {table}")).scalar_one()


# --------------------------------------------------------------------------- relationships


def test_relationships_load_after_reload(db_engine: Engine) -> None:
    factory = create_session_factory(db_engine)
    with factory() as session:
        heritage = make_category(session, "HERITAGE_TEST")
        museum = make_category(session, "MUSEUM_TEST")
        destination = make_destination(session, heritage)
        destination.categories.append(museum)
        destination.opening_hours.extend(
            [
                DestinationOpeningHours(day_of_week=2, open_time=time(14, 0), close_time=time(17, 0)),
                DestinationOpeningHours(day_of_week=2, open_time=time(9, 0), close_time=time(13, 0)),
            ]
        )
        user = make_user(session)
        user.preferred_categories.append(museum)
        session.add(
            RefreshToken(
                user=user,
                token_hash="a" * 64,
                family_id="00000000-0000-0000-0000-000000000001",
                expires_at=datetime.now(UTC) + timedelta(days=30),
            )
        )
        itinerary = make_itinerary(session, user)
        day1 = make_day(session, itinerary, 1)
        session.add(scheduled_stop(itinerary, day1, destination))
        session.commit()
        ids = (user.id, destination.id, itinerary.id)

    with factory() as session:
        user = session.get_one(User, ids[0])
        assert [c.code for c in user.preferred_categories] == ["MUSEUM_TEST"]
        assert len(user.refresh_tokens) == 1
        assert [i.id for i in user.itineraries] == [ids[2]]

        destination = session.get_one(Destination, ids[1])
        assert destination.primary_category.code == "HERITAGE_TEST"
        assert {c.code for c in destination.categories} == {"HERITAGE_TEST", "MUSEUM_TEST"}
        assert [(h.day_of_week, h.open_time) for h in destination.opening_hours] == [
            (2, time(9, 0)),
            (2, time(14, 0)),
        ]

        itinerary = session.get_one(Itinerary, ids[2])
        assert itinerary.user.id == ids[0]
        assert [d.day_number for d in itinerary.days] == [1]
        stop = itinerary.stops[0]
        assert stop.day is itinerary.days[0]
        assert itinerary.days[0].stops == [stop]
        assert stop.destination.id == ids[1]
        assert stop.status is StopStatus.SCHEDULED


def test_defaults_are_applied_by_the_database(db_session: Session) -> None:
    db_session.execute(
        text(
            "INSERT INTO users (email, password_hash, display_name, created_at, updated_at) "
            "VALUES ('raw@example.test', 'h', 'Raw', '2027-01-01 00:00:00', '2027-01-01 00:00:00')"
        )
    )
    user = db_session.scalars(select(User).where(User.email == "raw@example.test")).one()
    assert user.pace is Pace.MODERATE
    assert user.token_version == 0
    assert user.default_day_start_time == time(9, 0)
    assert user.default_day_end_time == time(18, 0)

    category = make_category(db_session)
    destination = make_destination(db_session, category)
    db_session.refresh(destination)
    assert destination.is_active is True
    assert destination.opening_hours_status is OpeningHoursStatus.UNKNOWN

    day = make_day(db_session, make_itinerary(db_session, user))
    db_session.refresh(day)
    assert day.issues == []


def test_timestamps_are_timezone_aware_utc(db_engine: Engine) -> None:
    factory = create_session_factory(db_engine)
    with factory() as session:
        user_id = make_user(session).id
        session.commit()
    with factory() as session:
        user = session.get_one(User, user_id)
        assert user.created_at.tzinfo is UTC
        assert user.updated_at.tzinfo is UTC
        assert abs(datetime.now(UTC) - user.created_at) < timedelta(minutes=1)


def test_naive_timestamps_are_rejected(db_session: Session) -> None:
    user = make_user(db_session)
    user.questionnaire_completed_at = datetime(2027, 1, 1, 12, 0)  # naive
    with pytest.raises(StatementError, match="timezone-aware"):
        db_session.flush()


# --------------------------------------------------------------------------- foreign keys


def test_foreign_keys_are_enforced(db_engine: Engine) -> None:
    with db_engine.connect() as connection:
        assert connection.execute(text("PRAGMA foreign_keys")).scalar_one() == 1


@pytest.mark.parametrize(
    "statement",
    [
        "INSERT INTO refresh_tokens (user_id, token_hash, family_id, created_at, expires_at) "
        "VALUES (999, '{h}', 'f', '2027-01-01 00:00:00', '2027-02-01 00:00:00')",
        "INSERT INTO itineraries (user_id, title, start_date, end_date, start_location_label, "
        "start_latitude, start_longitude, trip_style, pace, feasibility_status, algorithm_version, "
        "created_at, updated_at) VALUES (999, 't', '2027-01-01', '2027-01-01', 's', 10, 76, "
        "'TOURING', 'MODERATE', 'FEASIBLE', 'v', '2027-01-01 00:00:00', '2027-01-01 00:00:00')",
        "INSERT INTO destination_opening_hours (destination_id, day_of_week, open_time, close_time) "
        "VALUES (999, 1, '09:00:00.000000', '17:00:00.000000')",
        "INSERT INTO user_preferred_categories (user_id, category_id) VALUES (999, 999)",
    ],
)
def test_invalid_references_are_rejected(db_session: Session, statement: str) -> None:
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.execute(text(statement.format(h="b" * 64)))


def test_destination_requires_existing_primary_category(db_session: Session) -> None:
    category = make_category(db_session)
    destination = make_destination(db_session, category)
    destination.primary_category_id = 999
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.flush()


def test_stop_requires_existing_destination(db_session: Session) -> None:
    itinerary = make_itinerary(db_session, make_user(db_session))
    db_session.add(
        ItineraryStop(
            itinerary=itinerary,
            destination_id=999,
            priority=StopPriority.NORMAL,
            status=StopStatus.UNSCHEDULED,
        )
    )
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.flush()


# --------------------------------------------------------------------------- unique constraints


def test_unique_email(db_session: Session) -> None:
    make_user(db_session, "same@example.test")
    with pytest.raises(IntegrityError, match="UNIQUE"):
        make_user(db_session, "same@example.test")


def test_unique_category_code_and_destination_slug(db_session: Session) -> None:
    category = make_category(db_session, "DUP_CODE")
    make_destination(db_session, category, "dup-slug")
    with pytest.raises(IntegrityError, match="UNIQUE"):
        make_destination(db_session, category, "dup-slug")
    db_session.rollback()
    make_category(db_session, "DUP_CODE")
    with pytest.raises(IntegrityError, match="UNIQUE"):
        make_category(db_session, "DUP_CODE")


def test_unique_refresh_token_hash(db_session: Session) -> None:
    user = make_user(db_session)
    expires = datetime.now(UTC) + timedelta(days=1)
    for _ in range(2):
        db_session.add(RefreshToken(user=user, token_hash="c" * 64, family_id="f", expires_at=expires))
    with pytest.raises(IntegrityError, match="UNIQUE"):
        db_session.flush()


def test_unique_opening_interval(db_session: Session) -> None:
    destination = make_destination(db_session, make_category(db_session))
    for _ in range(2):
        destination.opening_hours.append(
            DestinationOpeningHours(day_of_week=1, open_time=time(9, 0), close_time=time(12, 0))
        )
    with pytest.raises(IntegrityError, match="UNIQUE"):
        db_session.flush()


def test_unique_day_number_per_itinerary(db_session: Session) -> None:
    itinerary = make_itinerary(db_session, make_user(db_session))
    make_day(db_session, itinerary, 1)
    with pytest.raises(IntegrityError, match="UNIQUE"):
        make_day(db_session, itinerary, 1)


def test_destination_appears_once_per_itinerary(db_session: Session) -> None:
    destination = make_destination(db_session, make_category(db_session))
    itinerary = make_itinerary(db_session, make_user(db_session))
    for _ in range(2):
        db_session.add(
            ItineraryStop(
                itinerary=itinerary,
                destination=destination,
                priority=StopPriority.NORMAL,
                status=StopStatus.UNSCHEDULED,
            )
        )
    with pytest.raises(IntegrityError, match="UNIQUE"):
        db_session.flush()


def test_sequence_number_unique_within_day(db_session: Session) -> None:
    category = make_category(db_session)
    first = make_destination(db_session, category, "seq-a")
    second = make_destination(db_session, category, "seq-b")
    itinerary = make_itinerary(db_session, make_user(db_session))
    day = make_day(db_session, itinerary)
    db_session.add_all(
        [scheduled_stop(itinerary, day, first, 1), scheduled_stop(itinerary, day, second, 1)]
    )
    with pytest.raises(IntegrityError, match="UNIQUE"):
        db_session.flush()


def test_multiple_unscheduled_stops_allowed(db_session: Session) -> None:
    """NULL day/sequence values do not collide in the (day, sequence) unique constraint."""
    category = make_category(db_session)
    itinerary = make_itinerary(db_session, make_user(db_session))
    for slug in ("free-a", "free-b"):
        db_session.add(
            ItineraryStop(
                itinerary=itinerary,
                destination=make_destination(db_session, category, slug),
                priority=StopPriority.NORMAL,
                status=StopStatus.UNSCHEDULED,
                unscheduled_reason="INSUFFICIENT_TIME",
            )
        )
    db_session.flush()
    assert count(db_session, "itinerary_stops") == 2


# --------------------------------------------------------------------------- check constraints


@pytest.mark.parametrize(
    ("statement", "constraint"),
    [
        ("UPDATE users SET pace = 'FAST'", "ck_users_pace"),
        ("UPDATE users SET email = 'UPPER@example.test'", "ck_users_email_lower_case"),
        (
            "UPDATE users SET default_day_start_time = '19:00:00.000000'",
            "ck_users_default_day_window_order",
        ),
        ("UPDATE destinations SET district = 'ATLANTIS'", "ck_destinations_district"),
        ("UPDATE destinations SET latitude = 95", "ck_destinations_latitude_range"),
        ("UPDATE destinations SET entry_fee_domestic_adult_inr = 10", "ck_destinations_fee_amounts_only_when_paid"),
        ("UPDATE destinations SET image_ref = 'x.webp'", "ck_destinations_image_requires_attribution"),
        (
            "UPDATE destinations SET opening_hours_status = 'VERIFIED'",
            "ck_destinations_verified_hours_require_date",
        ),
        ("UPDATE destinations SET slug = 'Upper-Case'", "ck_destinations_slug_lower_case"),
        ("UPDATE categories SET code = 'lower'", "ck_categories_code_upper_case"),
        ("UPDATE categories SET default_visit_minutes = 5", "ck_categories_default_visit_minutes_range"),
        ("UPDATE itineraries SET end_date = '2026-01-01'", "ck_itineraries_date_range_order"),
        ("UPDATE itineraries SET trip_style = 'ROAD_TRIP'", "ck_itineraries_trip_style"),
        ("UPDATE itinerary_days SET day_end_time = '07:00:00.000000'", "ck_itinerary_days_day_window_order"),
        ("UPDATE itinerary_stops SET status = 'UNSCHEDULED'", "ck_itinerary_stops_status_matches_schedule"),
        ("UPDATE itinerary_stops SET visit_minutes = 5", "ck_itinerary_stops_visit_minutes_range"),
    ],
)
def test_check_constraints_reject_invalid_values(
    db_session: Session, statement: str, constraint: str
) -> None:
    category = make_category(db_session)
    destination = make_destination(db_session, category)
    itinerary = make_itinerary(db_session, make_user(db_session))
    db_session.add(scheduled_stop(itinerary, make_day(db_session, itinerary), destination))
    db_session.flush()
    with pytest.raises(IntegrityError, match=constraint):
        db_session.execute(text(statement))


def test_opening_hours_must_not_cross_midnight(db_session: Session) -> None:
    destination = make_destination(db_session, make_category(db_session))
    destination.opening_hours.append(
        DestinationOpeningHours(day_of_week=8, open_time=time(9, 0), close_time=time(17, 0))
    )
    with pytest.raises(IntegrityError, match="ck_destination_opening_hours_day_of_week_range"):
        db_session.flush()
    db_session.rollback()
    destination = make_destination(db_session, make_category(db_session), "night-test")
    destination.opening_hours.append(
        DestinationOpeningHours(day_of_week=1, open_time=time(22, 0), close_time=time(2, 0))
    )
    with pytest.raises(IntegrityError, match="ck_destination_opening_hours_open_before_close"):
        db_session.flush()


def test_orm_rejects_unknown_enum_value(db_session: Session) -> None:
    user = make_user(db_session)
    user.pace = "FAST"  # type: ignore[assignment]
    with pytest.raises(StatementError, match="FAST"):
        db_session.flush()


# --------------------------------------------------------------------------- cascades


def _populated_user(session: Session, email: str) -> tuple[User, Destination]:
    category = make_category(session, f"CAT_{email.split('@')[0].upper()}")
    destination = make_destination(session, category, f"place-{email.split('@')[0]}")
    user = make_user(session, email)
    user.preferred_categories.append(category)
    session.add(
        RefreshToken(
            user=user,
            token_hash=email[0] * 64,
            family_id="f",
            expires_at=datetime.now(UTC) + timedelta(days=1),
        )
    )
    itinerary = make_itinerary(session, user, f"Trip of {email}")
    session.add(scheduled_stop(itinerary, make_day(session, itinerary), destination))
    session.flush()
    return user, destination


def test_deleting_user_cascades_to_owned_rows_only(db_session: Session) -> None:
    alice, _ = _populated_user(db_session, "alice@example.test")
    _bob, _ = _populated_user(db_session, "bob@example.test")
    db_session.commit()

    db_session.delete(alice)
    db_session.commit()

    assert count(db_session, "users") == 1
    assert count(db_session, "refresh_tokens") == 1
    assert count(db_session, "user_preferred_categories") == 1
    assert count(db_session, "itineraries") == 1
    assert count(db_session, "itinerary_days") == 1
    assert count(db_session, "itinerary_stops") == 1
    # Catalogue rows are not owned by users and survive.
    assert count(db_session, "categories") == 2
    assert count(db_session, "destinations") == 2


def test_deleting_itinerary_cascades_to_days_and_stops(db_session: Session) -> None:
    user, _ = _populated_user(db_session, "carol@example.test")
    db_session.commit()
    db_session.delete(user.itineraries[0])
    db_session.commit()
    assert count(db_session, "itineraries") == 0
    assert count(db_session, "itinerary_days") == 0
    assert count(db_session, "itinerary_stops") == 0
    assert count(db_session, "users") == 1


def test_deleting_day_cascades_to_its_stops(db_session: Session) -> None:
    user, _ = _populated_user(db_session, "dave@example.test")
    db_session.commit()
    db_session.execute(text("DELETE FROM itinerary_days"))
    db_session.commit()
    assert count(db_session, "itinerary_stops") == 0
    assert count(db_session, "itineraries") == 1


def test_destination_in_itinerary_cannot_be_deleted(db_session: Session) -> None:
    _, destination = _populated_user(db_session, "erin@example.test")
    db_session.commit()
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.execute(text("DELETE FROM destinations WHERE id = :id"), {"id": destination.id})


def test_category_in_use_cannot_be_deleted(db_session: Session) -> None:
    _populated_user(db_session, "fay@example.test")
    db_session.commit()
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.execute(text("DELETE FROM categories"))


def test_deleting_unused_destination_cascades_to_hours_and_category_links(db_session: Session) -> None:
    destination = make_destination(db_session, make_category(db_session))
    destination.opening_hours.append(
        DestinationOpeningHours(day_of_week=1, open_time=time(9, 0), close_time=time(17, 0))
    )
    db_session.commit()
    db_session.execute(text("DELETE FROM destinations"))
    db_session.commit()
    assert count(db_session, "destination_opening_hours") == 0
    assert count(db_session, "destination_categories") == 0
    assert count(db_session, "categories") == 1


# --------------------------------------------------------------------------- ownership


def test_stop_cannot_reference_a_day_of_another_itinerary(db_session: Session) -> None:
    """Composite FK: a stop's day must belong to the stop's own itinerary."""
    destination = make_destination(db_session, make_category(db_session))
    alice_trip = make_itinerary(db_session, make_user(db_session, "alice@example.test"))
    bob_trip = make_itinerary(db_session, make_user(db_session, "bob@example.test"))
    bob_day = make_day(db_session, bob_trip)
    db_session.commit()

    stop = scheduled_stop(alice_trip, bob_day, destination)
    stop.itinerary = alice_trip  # day belongs to Bob, stop belongs to Alice
    db_session.add(stop)
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.flush()


def test_cross_itinerary_day_rejected_at_sql_level(db_session: Session) -> None:
    destination = make_destination(db_session, make_category(db_session))
    alice_trip = make_itinerary(db_session, make_user(db_session, "alice@example.test"))
    bob_day = make_day(db_session, make_itinerary(db_session, make_user(db_session, "bob@example.test")))
    db_session.commit()
    with pytest.raises(IntegrityError, match="FOREIGN KEY"):
        db_session.execute(
            text(
                "INSERT INTO itinerary_stops (itinerary_id, itinerary_day_id, destination_id, "
                "priority, status, sequence_number, arrival_time, departure_time, issues) VALUES "
                "(:itinerary, :day, :destination, 'HIGH', 'SCHEDULED', 1, '09:00:00.000000', "
                "'10:00:00.000000', '[]')"
            ),
            {"itinerary": alice_trip.id, "day": bob_day.id, "destination": destination.id},
        )


def test_itinerary_requires_an_owner(db_session: Session) -> None:
    itinerary = make_itinerary(db_session, make_user(db_session))
    itinerary.user_id = None  # type: ignore[assignment]
    with pytest.raises(IntegrityError, match="NOT NULL"):
        db_session.flush()


def test_users_only_see_their_own_itineraries(db_session: Session) -> None:
    alice = make_user(db_session, "alice@example.test")
    bob = make_user(db_session, "bob@example.test")
    make_itinerary(db_session, alice, "Alice 1")
    make_itinerary(db_session, alice, "Alice 2")
    make_itinerary(db_session, bob, "Bob 1")
    db_session.commit()

    assert sorted(i.title for i in alice.itineraries) == ["Alice 1", "Alice 2"]
    assert [i.title for i in bob.itineraries] == ["Bob 1"]
    owned_by_bob = db_session.scalar(
        select(func.count()).select_from(Itinerary).where(Itinerary.user_id == bob.id)
    )
    assert owned_by_bob == 1


# --------------------------------------------------------------------------- ORM cascade parity


@pytest.mark.parametrize("load_stops", [True, False])
def test_orm_deleting_day_deletes_its_stops_whether_or_not_loaded(
    db_engine: Engine, load_stops: bool
) -> None:
    """ORM behaviour must match ON DELETE CASCADE regardless of collection load state."""
    factory = create_session_factory(db_engine)
    with factory() as session:
        destination = make_destination(session, make_category(session))
        itinerary = make_itinerary(session, make_user(session))
        day = make_day(session, itinerary)
        session.add(scheduled_stop(itinerary, day, destination))
        session.commit()
        day_id = day.id

    with factory() as session:
        day = session.get_one(ItineraryDay, day_id)
        if load_stops:
            assert len(day.stops) == 1
        session.delete(day)
        session.commit()
        assert count(session, "itinerary_days") == 0
        assert count(session, "itinerary_stops") == 0
        assert count(session, "itineraries") == 1


def test_detaching_scheduled_stop_from_day_without_unscheduling_is_rejected(
    db_session: Session,
) -> None:
    """Removing a stop from day.stops never deletes it; the CHECK forbids a half-unscheduled stop."""
    destination = make_destination(db_session, make_category(db_session))
    itinerary = make_itinerary(db_session, make_user(db_session))
    day = make_day(db_session, itinerary)
    stop = scheduled_stop(itinerary, day, destination)
    db_session.add(stop)
    db_session.flush()

    day.stops.remove(stop)
    with pytest.raises(IntegrityError, match="ck_itinerary_stops_status_matches_schedule"):
        db_session.flush()


def test_unscheduling_a_stop_correctly_keeps_it(db_session: Session) -> None:
    destination = make_destination(db_session, make_category(db_session))
    itinerary = make_itinerary(db_session, make_user(db_session))
    day = make_day(db_session, itinerary)
    stop = scheduled_stop(itinerary, day, destination)
    db_session.add(stop)
    db_session.flush()

    stop.day = None
    stop.status = StopStatus.UNSCHEDULED
    stop.sequence_number = None
    stop.unscheduled_reason = "INSUFFICIENT_TIME"
    db_session.flush()
    assert count(db_session, "itinerary_stops") == 1
    assert day.stops == []
