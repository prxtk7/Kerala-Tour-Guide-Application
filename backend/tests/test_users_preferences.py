"""Travel preferences: ``GET``/``PUT /users/me/preferences`` (TECHNICAL_DESIGN §C5.5, §C5.6;
FR-010, FR-011, NFR-004).

Categories here are synthetic test rows, not catalogue data (Q-19).
"""

from typing import Any

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import func, select

from app.db.models import Category, User, user_preferred_categories
from tests.test_auth import API, db, error_code, register

PREFERENCES = f"{API}/users/me/preferences"


def _seed_categories(app: FastAPI, count: int = 13) -> list[str]:
    """Synthetic categories; display order is the reverse of code order, to test ordering."""
    codes = [f"SYNTHETIC_{chr(ord('A') + i)}" for i in range(count)]
    with db(app) as session:
        for i, code in enumerate(codes):
            session.add(
                Category(
                    code=code,
                    name=f"Synthetic {i}",
                    default_visit_minutes=60,
                    display_order=count - i,
                )
            )
        session.commit()
    return codes


def _auth(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def _body(**overrides: Any) -> dict[str, Any]:
    body: dict[str, Any] = {
        "preferred_category_codes": [],
        "pace": "MODERATE",
        "default_day_start_time": "09:00",
        "default_day_end_time": "18:00",
    }
    body.update(overrides)
    return body


@pytest.fixture
def token(client: TestClient) -> str:
    return str(register(client)["tokens"]["access_token"])


def test_defaults_after_registration(client: TestClient, token: str) -> None:
    response = client.get(PREFERENCES, headers=_auth(token))
    assert response.status_code == 200
    assert response.json() == {
        "preferred_category_codes": [],
        "pace": "MODERATE",
        "default_day_start_time": "09:00",
        "default_day_end_time": "18:00",
        "questionnaire_completed": False,
    }


@pytest.mark.parametrize("method", ["get", "put"])
def test_requires_authentication(client: TestClient, method: str) -> None:
    response = client.request(method.upper(), PREFERENCES, json=_body())
    assert response.status_code == 401
    assert error_code(response) == "TOKEN_MISSING"


def test_questionnaire_journey_replaces_everything(
    client: TestClient, app: FastAPI, token: str
) -> None:
    codes = _seed_categories(app)
    chosen = [codes[0], codes[5], codes[2]]
    response = client.put(
        PREFERENCES,
        headers=_auth(token),
        json=_body(
            preferred_category_codes=chosen,
            pace="RELAXED",
            default_day_start_time="08:30",
            default_day_end_time="18:30",
            mark_questionnaire_completed=True,
        ),
    )
    assert response.status_code == 200, response.text
    body = response.json()
    # Ordered by category display order (here: descending code).
    assert body["preferred_category_codes"] == [codes[5], codes[2], codes[0]]
    assert body["pace"] == "RELAXED"
    assert (body["default_day_start_time"], body["default_day_end_time"]) == ("08:30", "18:30")
    assert body["questionnaire_completed"] is True
    assert client.get(PREFERENCES, headers=_auth(token)).json() == body
    me = client.get(f"{API}/users/me", headers=_auth(token)).json()
    assert me["questionnaire_completed"] is True

    # Full replacement: categories can be cleared; completion is never undone.
    response = client.put(
        PREFERENCES, headers=_auth(token), json=_body(mark_questionnaire_completed=False)
    )
    assert response.json() == {
        "preferred_category_codes": [],
        "pace": "MODERATE",
        "default_day_start_time": "09:00",
        "default_day_end_time": "18:00",
        "questionnaire_completed": True,
    }


def test_completion_time_is_set_once(client: TestClient, app: FastAPI, token: str) -> None:
    client.put(PREFERENCES, headers=_auth(token), json=_body(mark_questionnaire_completed=True))
    with db(app) as session:
        first = session.scalars(select(User.questionnaire_completed_at)).one()
    client.put(PREFERENCES, headers=_auth(token), json=_body(mark_questionnaire_completed=True))
    with db(app) as session:
        assert session.scalars(select(User.questionnaire_completed_at)).one() == first
    assert first is not None


def test_saving_without_the_flag_leaves_the_questionnaire_open(
    client: TestClient, token: str
) -> None:
    response = client.put(PREFERENCES, headers=_auth(token), json=_body(pace="PACKED"))
    assert response.status_code == 200
    assert response.json()["questionnaire_completed"] is False
    assert response.json()["pace"] == "PACKED"


def test_unknown_category_is_rejected_and_nothing_changes(
    client: TestClient, app: FastAPI, token: str
) -> None:
    codes = _seed_categories(app, 2)
    response = client.put(
        PREFERENCES,
        headers=_auth(token),
        json=_body(preferred_category_codes=[codes[0], "NOT_A_CATEGORY"], pace="PACKED"),
    )
    assert response.status_code == 422
    error = response.json()["error"]
    assert error["code"] == "VALIDATION_ERROR"
    assert error["details"] == [
        {
            "field": "preferred_category_codes",
            "code": "UNKNOWN_CATEGORY",
            "message": "Unknown category code.",
        }
    ]
    assert client.get(PREFERENCES, headers=_auth(token)).json()["pace"] == "MODERATE"


def test_repeated_codes_are_ignored(client: TestClient, app: FastAPI, token: str) -> None:
    codes = _seed_categories(app, 2)
    response = client.put(
        PREFERENCES,
        headers=_auth(token),
        json=_body(preferred_category_codes=[codes[0], codes[0], codes[1]]),
    )
    assert response.status_code == 200
    assert sorted(response.json()["preferred_category_codes"]) == codes
    with db(app) as session:
        assert session.scalar(select(func.count()).select_from(user_preferred_categories)) == 2


def test_at_most_twelve_codes(client: TestClient, app: FastAPI, token: str) -> None:
    codes = _seed_categories(app, 13)
    assert client.put(
        PREFERENCES, headers=_auth(token), json=_body(preferred_category_codes=codes[:12])
    ).status_code == 200
    response = client.put(
        PREFERENCES, headers=_auth(token), json=_body(preferred_category_codes=codes)
    )
    assert response.status_code == 422
    assert response.json()["error"]["details"][0]["field"] == "preferred_category_codes"
    assert response.json()["error"]["details"][0]["code"] == "TOO_LONG"


@pytest.mark.parametrize(
    ("start", "end", "ok"),
    [
        ("09:00", "11:00", True),  # exactly 120 minutes
        ("09:00", "10:59", False),
        ("06:00", "22:00", True),  # exactly 960 minutes
        ("06:00", "22:01", False),
        ("18:00", "09:00", False),  # end before start
        ("09:00", "09:00", False),
        ("00:00", "23:59", False),
    ],
)
def test_daily_window(client: TestClient, token: str, start: str, end: str, ok: bool) -> None:
    response = client.put(
        PREFERENCES,
        headers=_auth(token),
        json=_body(default_day_start_time=start, default_day_end_time=end),
    )
    if ok:
        assert response.status_code == 200, response.text
        assert response.json()["default_day_start_time"] == start
        assert response.json()["default_day_end_time"] == end
    else:
        assert response.status_code == 422
        assert response.json()["error"]["details"] == [
            {
                "field": "default_day_end_time",
                "code": "INVALID_TIME_WINDOW",
                "message": "The daily window must be 2 to 16 hours, with the start before the end.",
            }
        ]


@pytest.mark.parametrize(
    "overrides",
    [
        {"pace": "FAST"},
        {"default_day_start_time": "9:00"},
        {"default_day_start_time": "24:00"},
        {"default_day_end_time": "18:00:00"},
        {"preferred_category_codes": [""]},
        {"preferred_category_codes": "SYNTHETIC_A"},
        {"unexpected": True},
    ],
)
def test_schema_validation(client: TestClient, token: str, overrides: dict[str, Any]) -> None:
    response = client.put(PREFERENCES, headers=_auth(token), json=_body(**overrides))
    assert response.status_code == 422
    assert error_code(response) == "VALIDATION_ERROR"


@pytest.mark.parametrize("missing", ["preferred_category_codes", "pace", "default_day_start_time"])
def test_full_replacement_requires_every_field(
    client: TestClient, token: str, missing: str
) -> None:
    body = _body()
    del body[missing]
    response = client.put(PREFERENCES, headers=_auth(token), json=body)
    assert response.status_code == 422
    assert response.json()["error"]["details"][0]["field"] == missing


def test_each_user_sees_only_their_own_preferences(client: TestClient, app: FastAPI) -> None:
    codes = _seed_categories(app, 2)
    first = register(client, "first@example.com")["tokens"]["access_token"]
    second = register(client, "second@example.com")["tokens"]["access_token"]
    client.put(
        PREFERENCES,
        headers=_auth(first),
        json=_body(preferred_category_codes=[codes[0]], pace="PACKED"),
    )
    other = client.get(PREFERENCES, headers=_auth(second)).json()
    assert other["preferred_category_codes"] == []
    assert other["pace"] == "MODERATE"


def test_account_cascade_removes_preferred_categories(
    client: TestClient, app: FastAPI, token: str
) -> None:
    codes = _seed_categories(app, 1)
    client.put(PREFERENCES, headers=_auth(token), json=_body(preferred_category_codes=codes))
    with db(app) as session:
        user = session.scalars(select(User)).one()
        session.delete(user)
        session.commit()
        assert session.scalar(select(func.count()).select_from(user_preferred_categories)) == 0
        assert session.scalar(select(func.count()).select_from(Category)) == 1
