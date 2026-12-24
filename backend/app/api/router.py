"""Central API router. Feature routers are included here; the version prefix is
applied once, in ``app.main``."""

from fastapi import APIRouter

from app.api import auth, catalogue, health, itineraries, users

api_router = APIRouter()
api_router.include_router(health.router)
api_router.include_router(auth.router)
api_router.include_router(users.router)
api_router.include_router(catalogue.router)
api_router.include_router(itineraries.router)
