"""Public catalogue API (TECHNICAL_DESIGN §C6, §C7): reference data, search, filters,
sorting, pagination, markers with ETags, details with the four opening-hours states,
image resolution, caching headers, validation and database failures.

Data is loaded through the importer and is entirely synthetic.
"""

import hashlib
import shutil
import sqlite3
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from datetime import date
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import exc as sa_exc

from app.core.config import ConfigurationError
from app.db.session import create_db_engine, create_session_factory
from app.main import create_app
from app.services import catalogue as catalogue_service
from app.services.catalogue_import import run_import
from tests.catalogue_fixtures import destination, hours, write_catalogue
from tests.conftest import make_settings, sqlite_url

API = "/api/v1"
SUMMARY_KEYS = {
    "id", "slug", "name", "short_description", "district", "primary_category", "category_codes",
    "latitude", "longitude", "visit_minutes", "visit_duration_basis", "opening_hours_status",
    "image_url", "image_alt_text", "is_active",
}
DETAIL_KEYS = SUMMARY_KEYS | {
    "description", "location_text", "categories", "opening_hours", "closed_days_of_week",
    "known_closed_days_of_week", "opening_hours_warning", "entry_fee", "website_url", "notes", "image", "source",
    "last_verified_on",
}
INTERNAL = ("name_key", "search_text", "created_at", "updated_at", "image_ref", "primary_category_id")
IMAGE = {
    "image_ref": "synthetic/alpha.jpg",
    "image_attribution": "Synthetic photographer",
    "image_licence": "CC0",
    "image_alt_text": "Synthetic alt text",
    "image_source_url": "https://example.org/image-page",
}


@contextmanager
def connect(path: Path) -> Iterator[sqlite3.Connection]:
    """A raw connection that is committed and always closed."""
    connection = sqlite3.connect(path)
    try:
        yield connection
        connection.commit()
    finally:
        connection.close()


class Catalogue:
    """A running app on a private database, plus a way to import synthetic CSV rows."""

    def __init__(self, client: TestClient, database: Path, data_dir: Path) -> None:
        self.client = client
        self.database = database
        self.data_dir = data_dir

    def load(self, rows: list[dict[str, Any]], opening_hours: list[dict[str, Any]] | None = None,
             **options: Any) -> None:
        write_catalogue(self.data_dir, rows, opening_hours)
        engine = create_db_engine(sqlite_url(self.database))
        try:
            result = run_import(
                create_session_factory(engine), self.data_dir, today=date(2026, 11, 24), **options
            )
        finally:
            engine.dispose()
        assert result.exit_code == 0, result.issues.items

    def id_of(self, slug: str) -> int:
        with connect(self.database) as connection:
            return int(connection.execute("SELECT id FROM destinations WHERE slug = ?", (slug,)).fetchone()[0])

    def get(self, path: str, **kwargs: Any) -> Any:
        return self.client.get(f"{API}{path}", **kwargs)


@pytest.fixture
def make_catalogue(migrated_template: Path, tmp_path: Path) -> Iterator[Callable[..., Catalogue]]:
    clients: list[TestClient] = []

    def factory(**settings: Any) -> Catalogue:
        database = tmp_path / f"catalogue-{len(clients)}.db"
        shutil.copyfile(migrated_template, database)
        client = TestClient(create_app(make_settings(sqlite_url(database), **settings)))
        client.__enter__()
        clients.append(client)
        return Catalogue(client, database, tmp_path / f"data-{len(clients)}")

    yield factory
    for client in clients:
        client.__exit__(None, None, None)


@pytest.fixture
def catalogue(make_catalogue: Callable[..., Catalogue]) -> Catalogue:
    return make_catalogue()


def items(response: Any) -> list[dict[str, Any]]:
    assert response.status_code == 200, response.text
    return response.json()["items"]


def slugs(response: Any) -> list[str]:
    return [item["slug"] for item in items(response)]


def assert_validation(response: Any, *expected: tuple[str, str]) -> None:
    assert response.status_code == 422, response.text
    assert response.headers["Cache-Control"] == "no-store"
    error = response.json()["error"]
    assert error["code"] == "VALIDATION_ERROR"
    assert error["request_id"] == response.headers["X-Request-ID"]
    found = {(d["field"], d["code"]) for d in error["details"]}
    assert set(expected) <= found, found


# =========================================================================== reference data


def test_districts(catalogue: Catalogue) -> None:
    response = catalogue.get("/districts", headers={"Authorization": "Bearer not-a-token"})
    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "public, max-age=86400"
    body = response.json()
    assert len(body) == 14
    assert body[0] == {"code": "THIRUVANANTHAPURAM", "name": "Thiruvananthapuram"}
    assert {"code": "ERNAKULAM", "name": "Ernakulam"} in body


def test_categories_ordered_by_display_order_then_code(catalogue: Catalogue) -> None:
    assert catalogue.get("/categories").json() == []
    catalogue.load([destination()])
    with connect(catalogue.database) as connection:
        connection.execute("UPDATE categories SET display_order = 1 WHERE code = 'MUSEUM'")
    response = catalogue.get("/categories")
    assert response.headers["Cache-Control"] == "public, max-age=3600"
    body = response.json()
    assert [c["code"] for c in body] == ["BEACH", "MUSEUM", "HERITAGE", "WILDLIFE", "ADVENTURE"]
    assert body[3] == {"code": "WILDLIFE", "name": "Wildlife & Nature", "default_visit_minutes": 240, "display_order": 4}
    assert all("id" not in c for c in body)


# =========================================================================== list


def test_empty_catalogue(catalogue: Catalogue) -> None:
    response = catalogue.get("/destinations")
    assert response.json() == {"items": [], "page": 1, "page_size": 20, "total_items": 0, "total_pages": 0}
    assert response.headers["Cache-Control"] == "public, max-age=300"


def test_list_returns_active_summaries_only(catalogue: Catalogue) -> None:
    catalogue.load([
        destination("synthetic-alpha", category_codes="MUSEUM|HERITAGE", typical_visit_minutes="45"),
        destination("synthetic-beta", is_active="false", latitude="10.5"),
    ])
    response = catalogue.get("/destinations", headers={"Authorization": "Bearer junk"})
    [item] = items(response)
    assert set(item) == SUMMARY_KEYS
    assert item["slug"] == "synthetic-alpha"
    assert item["district"] == {"code": "ERNAKULAM", "name": "Ernakulam"}
    assert item["primary_category"] == {"code": "MUSEUM", "name": "Museum"}
    assert item["category_codes"] == ["HERITAGE", "MUSEUM"]  # by display_order
    assert (item["visit_minutes"], item["visit_duration_basis"]) == (45, "CURATED")
    assert item["image_url"] is None and item["image_alt_text"] is None
    for name in INTERNAL:
        assert name not in response.text


def test_pagination(catalogue: Catalogue) -> None:
    catalogue.load([destination(f"synthetic-{n:02d}", name=f"Place {n:02d}", latitude=f"10.{n:02d}")
                    for n in range(1, 8)])
    page = catalogue.get("/destinations", params={"page_size": 3, "page": 2}).json()
    assert [i["slug"] for i in page["items"]] == ["synthetic-04", "synthetic-05", "synthetic-06"]
    assert (page["page"], page["page_size"], page["total_items"], page["total_pages"]) == (2, 3, 7, 3)
    last = catalogue.get("/destinations", params={"page_size": 3, "page": 3}).json()
    assert [i["slug"] for i in last["items"]] == ["synthetic-07"]
    beyond = catalogue.get("/destinations", params={"page_size": 3, "page": 4}).json()
    assert beyond["items"] == [] and beyond["total_items"] == 7 and beyond["total_pages"] == 3


# =========================================================================== search


@pytest.fixture
def searchable(catalogue: Catalogue) -> Catalogue:
    catalogue.load([
        destination("synthetic-kovalam", name="Kōvalam Synthetic Beach", category_codes="BEACH",
                    district="THIRUVANANTHAPURAM", latitude="8.4"),
        destination("synthetic-edakkal", name="Édakkal Synthetic Caves", category_codes="HERITAGE",
                    district="WAYANAD", latitude="11.6", typical_visit_minutes="30"),
        destination("synthetic-strasse", name="Straße Synthetic", location_text="Near the synthetic fort",
                    category_codes="MUSEUM|HERITAGE", latitude="10.1"),
        destination("synthetic-malayalam", name="ബീച്ച് Synthetic", description="A synthetic Fort story.",
                    category_codes="BEACH", district="KOLLAM", latitude="8.9", typical_visit_minutes="600"),
    ])
    return catalogue


@pytest.mark.parametrize(
    ("q", "expected"),
    [
        ("kovalam", ["synthetic-kovalam"]),
        ("KŌVALAM", ["synthetic-kovalam"]),
        ("Kōvalam", ["synthetic-kovalam"]),
        ("edakkal", ["synthetic-edakkal"]),
        ("ÉDAKKAL", ["synthetic-edakkal"]),
        ("strasse", ["synthetic-strasse"]),
        ("STRASSE", ["synthetic-strasse"]),
        ("ബീച്ച്", ["synthetic-malayalam"]),
        ("fort", ["synthetic-malayalam", "synthetic-strasse"]),  # location text and description
        ("fort story", ["synthetic-malayalam"]),  # terms combine with AND
        ("synthetic   (beach)", ["synthetic-kovalam"]),
        ("caves synthetic", ["synthetic-edakkal"]),
        ("nothing-matches", []),
        ("record", ["synthetic-malayalam", "synthetic-strasse", "synthetic-edakkal", "synthetic-kovalam"]),
    ],
)
def test_search(searchable: Catalogue, q: str, expected: list[str]) -> None:
    assert sorted(slugs(searchable.get("/destinations", params={"q": q}))) == sorted(expected)


def test_like_wildcards_are_literal(searchable: Catalogue) -> None:
    # Folding turns %, _ and \ into separators, so they never reach LIKE from a query...
    assert catalogue_service.query_terms("s%c_d\\e") == ["s", "c", "d", "e"]
    assert_validation(searchable.get("/destinations", params={"q": "%_"}), ("q", "QUERY_TOO_SHORT"))
    # ...and escaping is still applied (defence in depth): a raw wildcard term is literal.
    assert catalogue_service.escape_like("a%b_c\\d") == "a\\%b\\_c\\\\d"
    engine = create_db_engine(sqlite_url(searchable.database))
    try:
        with create_session_factory(engine)() as session:
            for wildcard in ("%", "_", "s_n", "\\"):
                page = catalogue_service.search_destinations(
                    session, catalogue_service.DestinationQuery(terms=(wildcard,)), None
                )
                assert page.total_items == 0, wildcard
    finally:
        engine.dispose()


def test_district_and_category_filters_match_any_and_combine_with_and(searchable: Catalogue) -> None:
    get = lambda **p: sorted(slugs(searchable.get("/destinations", params=p)))  # noqa: E731
    assert get(district=["WAYANAD", "KOLLAM"]) == ["synthetic-edakkal", "synthetic-malayalam"]
    assert get(district=["KOLLAM", "KOLLAM"]) == ["synthetic-malayalam"]  # repeats ignored
    assert get(category="HERITAGE") == ["synthetic-edakkal", "synthetic-strasse"]  # primary or secondary
    assert get(category=["BEACH", "MUSEUM"]) == ["synthetic-kovalam", "synthetic-malayalam", "synthetic-strasse"]
    assert get(category="BEACH", district="KOLLAM") == ["synthetic-malayalam"]
    assert get(category="BEACH", q="kovalam") == ["synthetic-kovalam"]
    assert get(category="ADVENTURE") == []


def test_sorts(searchable: Catalogue) -> None:
    by = lambda sort: slugs(searchable.get("/destinations", params={"sort": sort}))  # noqa: E731
    assert by("name") == ["synthetic-edakkal", "synthetic-kovalam", "synthetic-strasse", "synthetic-malayalam"]
    assert by("district") == ["synthetic-strasse", "synthetic-malayalam", "synthetic-kovalam", "synthetic-edakkal"]
    # edakkal 30 (curated), kovalam 120 & strasse 60 (category defaults), malayalam 600
    assert by("visit_duration") == ["synthetic-edakkal", "synthetic-strasse", "synthetic-kovalam", "synthetic-malayalam"]
    default = items(searchable.get("/destinations", params={"sort": "visit_duration"}))
    assert [(i["visit_minutes"], i["visit_duration_basis"]) for i in default] == [
        (30, "CURATED"), (60, "CATEGORY_DEFAULT"), (120, "CATEGORY_DEFAULT"), (600, "CURATED"),
    ]


def test_ties_break_by_id(catalogue: Catalogue) -> None:
    catalogue.load([destination("synthetic-b", name="Same Name", latitude="10.1", district="KOLLAM"),
                    destination("synthetic-a", name="Same Name", latitude="10.3")])
    assert slugs(catalogue.get("/destinations")) == ["synthetic-b", "synthetic-a"]


@pytest.mark.parametrize(
    ("params", "field", "code"),
    [
        ({"q": "a"}, "q", "QUERY_TOO_SHORT"),
        ({"q": "!!"}, "q", "QUERY_TOO_SHORT"),
        ({"q": ""}, "q", "QUERY_TOO_SHORT"),
        ({"q": "x" * 101}, "q", "STRING_TOO_LONG"),
        ({"q": "ﷺ" * 10}, "q", "STRING_TOO_LONG"),  # 180 characters after folding
        ({"q": "a1 b2 c3 d4 e5 f6"}, "q", "TOO_MANY_TERMS"),
        ({"district": "Ernakulam"}, "district", "UNKNOWN_DISTRICT"),
        ({"district": ["ERNAKULAM", "NOWHERE"]}, "district", "UNKNOWN_DISTRICT"),
        ({"district": [f"D{n}" for n in range(15)]}, "district", "TOO_MANY_VALUES"),
        ({"category": "NOT_A_CATEGORY"}, "category", "UNKNOWN_CATEGORY"),
        ({"category": [f"C{n}" for n in range(21)]}, "category", "TOO_MANY_VALUES"),
        ({"sort": "popularity"}, "sort", "LITERAL_ERROR"),
        ({"page": 0}, "page", "GREATER_THAN_EQUAL"),
        ({"page": 1001}, "page", "LESS_THAN_EQUAL"),
        ({"page": "x"}, "page", "INT_PARSING"),
        ({"page_size": 0}, "page_size", "GREATER_THAN_EQUAL"),
        ({"page_size": 101}, "page_size", "LESS_THAN_EQUAL"),
    ],
)
def test_list_validation(catalogue: Catalogue, params: dict[str, Any], field: str, code: str) -> None:
    assert_validation(catalogue.get("/destinations", params=params), (field, code))


def test_several_invalid_fields_are_reported_together(catalogue: Catalogue) -> None:
    response = catalogue.get("/destinations", params={"q": "a", "district": "X", "category": "Y"})
    assert_validation(response, ("q", "QUERY_TOO_SHORT"), ("district", "UNKNOWN_DISTRICT"),
                      ("category", "UNKNOWN_CATEGORY"))


def test_unknown_parameters_are_ignored_and_no_rate_limit(catalogue: Catalogue) -> None:
    for _ in range(60):
        response = catalogue.get("/destinations", params={"unknown": "1", "is_active": "false"})
        assert response.status_code == 200


# =========================================================================== markers


def test_markers_etag_and_304(catalogue: Catalogue) -> None:
    catalogue.load([
        destination("synthetic-b", category_codes="MUSEUM|HERITAGE"),
        destination("synthetic-a", latitude="10.5"),
        destination("synthetic-c", is_active="false", latitude="11.0"),
    ])
    response = catalogue.get("/destinations/markers")
    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "public, max-age=300"
    assert response.headers["content-type"] == "application/json"
    body = response.json()
    assert body == {"items": [
        {"id": catalogue.id_of("synthetic-b"), "name": "Synthetic B", "latitude": 10.0, "longitude": 76.0,
         "primary_category_code": "MUSEUM"},
        {"id": catalogue.id_of("synthetic-a"), "name": "Synthetic A", "latitude": 10.5, "longitude": 76.0,
         "primary_category_code": "HERITAGE"},
    ]}
    etag = response.headers["ETag"]
    assert etag == f'"{hashlib.sha256(response.content).hexdigest()}"'

    for header in (etag, f"W/{etag}", f'"other", {etag}', "*"):
        cached = catalogue.get("/destinations/markers", headers={"If-None-Match": header})
        assert cached.status_code == 304, header
        assert cached.content == b""
        assert cached.headers["ETag"] == etag
    assert catalogue.get("/destinations/markers", headers={"If-None-Match": '"stale"'}).status_code == 200

    catalogue.load([destination("synthetic-b", name="Renamed B", category_codes="MUSEUM|HERITAGE"),
                    destination("synthetic-a", latitude="10.5"), destination("synthetic-c", latitude="11.0",
                                                                             is_active="false")])
    changed = catalogue.get("/destinations/markers", headers={"If-None-Match": etag})
    assert changed.status_code == 200 and changed.headers["ETag"] != etag


def test_markers_empty(catalogue: Catalogue) -> None:
    assert catalogue.get("/destinations/markers").json() == {"items": []}


# =========================================================================== detail


def test_detail_full_shape_and_inactive(make_catalogue: Callable[..., Catalogue]) -> None:
    catalogue = make_catalogue(image_base_url="https://images.example.org/destination-images/")
    catalogue.load([destination(
        "synthetic-alpha", is_active="false", description="Synthetic description.",
        location_text="Near synthetic town", category_codes="MUSEUM|HERITAGE",
        entry_fee_status="PAID", entry_fee_domestic_adult_inr="20", entry_fee_foreign_adult_inr="200",
        website_url="https://example.org/official", notes="Closed in monsoon (synthetic).",
        source_url="https://example.org/source", last_verified_on="2026-11-01", **IMAGE,
    )])
    response = catalogue.get(f"/destinations/{catalogue.id_of('synthetic-alpha')}")
    assert response.status_code == 200
    assert response.headers["Cache-Control"] == "public, max-age=300"
    body = response.json()
    assert set(body) == DETAIL_KEYS
    assert body["is_active"] is False
    assert body["categories"] == [{"code": "HERITAGE", "name": "Heritage"}, {"code": "MUSEUM", "name": "Museum"}]
    assert body["entry_fee"] == {"status": "PAID", "domestic_adult_inr": 20, "foreign_adult_inr": 200}
    assert body["image_url"] == "https://images.example.org/destination-images/synthetic/alpha.jpg"
    assert body["image_alt_text"] == "Synthetic alt text"
    assert body["image"] == {
        "url": "https://images.example.org/destination-images/synthetic/alpha.jpg",
        "alt_text": "Synthetic alt text",
        "attribution": "Synthetic photographer",
        "licence": "CC0",
        "source_url": "https://example.org/image-page",
    }
    assert body["source"] == {"name": "Synthetic test source", "url": "https://example.org/source",
                              "retrieved_on": "2026-10-01"}
    assert body["last_verified_on"] == "2026-11-01"
    assert body["notes"] == "Closed in monsoon (synthetic)."
    for name in INTERNAL:
        assert name not in response.text
    # Inactive destinations stay out of the list and the markers.
    assert catalogue.get("/destinations").json()["total_items"] == 0
    assert catalogue.get("/destinations/markers").json() == {"items": []}


def test_image_is_null_without_image_base_url(catalogue: Catalogue) -> None:
    catalogue.load([destination(**IMAGE)])
    body = catalogue.get(f"/destinations/{catalogue.id_of('synthetic-alpha')}").json()
    assert body["image"] is None and body["image_url"] is None and body["image_alt_text"] is None
    assert "synthetic/alpha.jpg" not in str(body)


def test_detail_opening_hours_four_states(catalogue: Catalogue) -> None:
    catalogue.load(
        [
            destination("synthetic-verified", opening_hours_status="VERIFIED", last_verified_on="2026-11-01"),
            destination("synthetic-unverified", opening_hours_status="UNVERIFIED", latitude="10.2"),
            destination("synthetic-unknown", opening_hours_status="UNKNOWN", latitude="10.4"),
            destination("synthetic-always", opening_hours_status="ALWAYS_OPEN", latitude="10.6"),
        ],
        [
            hours("synthetic-verified", 3, "14:00", "17:00"),
            hours("synthetic-verified", 2, "09:00", "12:00"),
            hours("synthetic-verified", 3, "09:00", "12:00"),
            # UNVERIFIED: Tuesday only; Monday has no period but is NOT closed.
            hours("synthetic-unverified", 2, "10:00", "16:00"),
        ],
    )

    def detail(slug: str) -> dict[str, Any]:
        return catalogue.get(f"/destinations/{catalogue.id_of(slug)}").json()

    verified = detail("synthetic-verified")
    assert verified["opening_hours"] == [
        {"day_of_week": 2, "open_time": "09:00", "close_time": "12:00"},
        {"day_of_week": 3, "open_time": "09:00", "close_time": "12:00"},
        {"day_of_week": 3, "open_time": "14:00", "close_time": "17:00"},
    ]
    assert verified["closed_days_of_week"] == [1, 4, 5, 6, 7]
    assert verified["opening_hours_warning"] is None

    unverified = detail("synthetic-unverified")
    assert unverified["opening_hours"] == [{"day_of_week": 2, "open_time": "10:00", "close_time": "16:00"}]
    assert unverified["closed_days_of_week"] is None  # Monday is not inferred closed
    assert unverified["opening_hours_warning"] == "HOURS_UNVERIFIED"

    unknown = detail("synthetic-unknown")
    assert (unknown["opening_hours"], unknown["closed_days_of_week"], unknown["opening_hours_warning"]) == (
        [], None, "HOURS_UNKNOWN")
    always = detail("synthetic-always")
    assert (always["opening_hours"], always["closed_days_of_week"], always["opening_hours_warning"]) == (
        [], None, None)


def test_verified_open_every_day_has_no_closed_days(catalogue: Catalogue) -> None:
    catalogue.load([destination(opening_hours_status="VERIFIED", last_verified_on="2026-11-01")],
                   [hours("synthetic-alpha", day, "09:00", "17:00") for day in range(1, 8)])
    body = catalogue.get(f"/destinations/{catalogue.id_of('synthetic-alpha')}").json()
    assert body["closed_days_of_week"] == []


@pytest.mark.parametrize("bad_id", ["0", "-1", "2147483648", "abc", "1.5"])
def test_detail_invalid_id(catalogue: Catalogue, bad_id: str) -> None:
    response = catalogue.get(f"/destinations/{bad_id}")
    assert response.status_code == 422
    assert response.headers["Cache-Control"] == "no-store"


def test_detail_not_found(catalogue: Catalogue) -> None:
    response = catalogue.get("/destinations/2147483647")
    assert response.status_code == 404
    assert response.json()["error"]["code"] == "DESTINATION_NOT_FOUND"
    assert response.headers["Cache-Control"] == "no-store"


# =========================================================================== database failures


def _locked() -> sa_exc.OperationalError:
    orig = sqlite3.OperationalError("database is locked")
    orig.sqlite_errorcode = 5  # type: ignore[attr-defined]
    return sa_exc.OperationalError("SELECT ...", {}, orig)


@pytest.mark.parametrize(
    ("path", "target"),
    [
        ("/destinations", "search_destinations"),
        ("/destinations/markers", "marker_payload"),
        ("/destinations/1", "get_destination"),
        ("/categories", "list_categories"),
    ],
)
@pytest.mark.parametrize(
    ("raised", "status_code", "code"),
    [
        (_locked(), 503, "SERVICE_UNAVAILABLE"),
        (sa_exc.ProgrammingError("SELECT ...", {}, Exception("bug")), 500, "INTERNAL_ERROR"),
    ],
)
def test_database_failures(
    catalogue: Catalogue, monkeypatch: pytest.MonkeyPatch, path: str, target: str,
    raised: Exception, status_code: int, code: str,
) -> None:
    def fail(*args: Any, **kwargs: Any) -> Any:
        raise raised

    monkeypatch.setattr(catalogue_service, target, fail)
    response = catalogue.get(path)
    assert response.status_code == status_code
    assert response.json()["error"]["code"] == code
    assert response.headers["Cache-Control"] == "no-store"
    assert ("Retry-After" in response.headers) is (status_code == 503)


def test_unreachable_database_returns_503(make_catalogue: Callable[..., Catalogue], tmp_path: Path) -> None:
    catalogue = make_catalogue()
    catalogue.client.app.state.session_factory = create_session_factory(  # type: ignore[attr-defined]
        create_db_engine(sqlite_url(tmp_path / "missing-dir" / "x.db"))
    )
    for path in ("/categories", "/destinations", "/destinations/markers", "/destinations/1"):
        response = catalogue.get(path)
        assert response.status_code == 503, path
        assert response.headers["Retry-After"] == "5"
    assert catalogue.get("/districts").status_code == 200  # no database needed


def test_missing_table_is_500_not_503(catalogue: Catalogue) -> None:
    with connect(catalogue.database) as connection:
        connection.execute("PRAGMA foreign_keys=OFF")
        connection.execute("DROP TABLE destination_opening_hours")
        connection.execute("ALTER TABLE destinations RENAME TO destinations_gone")
    response = catalogue.get("/destinations")
    assert response.status_code == 500
    assert response.json()["error"]["code"] == "INTERNAL_ERROR"


# =========================================================================== settings


def test_image_base_url_setting(tmp_path: Path) -> None:
    url = sqlite_url(tmp_path / "x.db")
    assert make_settings(url).image_base_url is None
    assert make_settings(url, image_base_url="  ").image_base_url is None
    assert make_settings(url, image_base_url="https://cdn.example.org/img/").image_base_url == (
        "https://cdn.example.org/img"
    )
    assert make_settings(url, image_base_url="http://localhost:8000/static").image_base_url == (
        "http://localhost:8000/static"
    )
    with pytest.raises(ConfigurationError, match="https"):
        make_settings(url, app_env="production", image_base_url="http://cdn.example.org")
    assert make_settings(url, app_env="production", image_base_url="https://cdn.example.org").image_base_url


@pytest.mark.parametrize(
    "good",
    [
        "https://cdn.example.org",
        "https://cdn.example.org:8443/destination-images",
        "https://203.0.113.7/img",
        "https://[2001:db8::1]/img",
        "http://localhost:8000/static/destination-images/",
        "https://cdn.example.org/a.b/c~d_e-f",
    ],
)
def test_image_base_url_accepted(tmp_path: Path, good: str) -> None:
    assert make_settings(sqlite_url(tmp_path / "x.db"), image_base_url=good).image_base_url == good.rstrip("/")


@pytest.mark.parametrize(
    "bad",
    [
        "ftp://x.org",
        "javascript:alert(1)",
        "data:text/html,x",
        "file:///srv/images",
        "/static",
        "static/images",
        "https://",
        "https://u:p@x.org",
        "https://x.org@evil.example",
        "https://x.org/?a=1",
        "https://x.org/?",
        "https://x.org/#f",
        "https://x.org/#",
        "https://x.org\\evil",  # browsers read a backslash as "/"
        "https://x.org\\@evil.example",
        "https://x.org%2F..",
        "https://x.org/img%2F..",
        "https://x.org/img/../other",
        "https://x.org/./img",
        "https://x.org:99999",
        "https://x.org:port",
        "https://ex ample.org",
        "https://x.org/a b",
        "https://x.org/\x00",
        "https://exämple.org",
        "https://-x.org",
        "https://x_y.org",
    ],
)
def test_image_base_url_rejected(tmp_path: Path, bad: str) -> None:
    with pytest.raises(ConfigurationError):
        make_settings(sqlite_url(tmp_path / "x.db"), image_base_url=bad)


@pytest.mark.parametrize(
    "stored",
    ["https://evil.example/a.jpg", "../../etc/a.jpg", "/abs/a.jpg", "a\\b.jpg", "a.jpg?x=1", "a.jpg#f", "%2e%2e/a.jpg"],
)
def test_unsafe_stored_image_ref_never_becomes_a_url(make_catalogue: Callable[..., Catalogue], stored: str) -> None:
    """Defence in depth: rows written outside the importer (legacy data, manual SQL) with
    an unsafe image_ref produce no image URL in the list, the markers or the detail."""
    catalogue = make_catalogue(image_base_url="https://images.example.org/destination-images")
    catalogue.load([destination(**IMAGE)])
    with connect(catalogue.database) as connection:
        connection.execute("UPDATE destinations SET image_ref = ?", (stored,))
    detail = catalogue.get(f"/destinations/{catalogue.id_of('synthetic-alpha')}").json()
    assert detail["image"] is None and detail["image_url"] is None and detail["image_alt_text"] is None
    [summary] = items(catalogue.get("/destinations"))
    assert summary["image_url"] is None
    assert stored not in catalogue.get("/destinations").text


def test_catalogue_never_writes(catalogue: Catalogue) -> None:
    catalogue.load([destination()])
    with connect(catalogue.database) as connection:
        before = connection.execute("SELECT * FROM destinations").fetchall()
    for path in ("/destinations", "/destinations/markers", f"/destinations/{catalogue.id_of('synthetic-alpha')}"):
        assert catalogue.get(path).status_code == 200
    with connect(catalogue.database) as connection:
        assert connection.execute("SELECT * FROM destinations").fetchall() == before
