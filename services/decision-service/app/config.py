from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Env-driven config. No database: this service is stateless, deciding from what the request
    body and Ingestion & RAG Service's retrieval give it."""

    model_config = SettingsConfigDict(case_sensitive=False)

    ingestion_service_url: str = "http://ingestion-rag-service:8000"

    system1_base_url: str = Field(default="http://laya-serve:8000", validation_alias="SYSTEM1_BASE_URL")
    system1_model: str = Field(default="", validation_alias="SYSTEM1_MODEL")
    system1_connect_timeout_seconds: float = 3.0
    system1_read_timeout_seconds: float = 10.0
    system1_max_retries: int = 1
    # P >= decided_threshold decides; otherwise UNCERTAIN.
    decided_threshold: float = 0.70
    # top two CHOICE options closer than this margin: UNCERTAIN.
    choice_margin: float = 0.10

    chunks_per_decision: int = 2
    # compact policy text per decision (~250 tokens; Laya's window is 512).
    policy_state_chars: int = 1000
    decision_timeout_seconds: float = 120.0
