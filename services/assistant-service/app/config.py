from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Env-driven config. No database: this service is stateless, orchestrating calls to Documents
    Service (token/document-readiness/filenames), Ingestion & RAG Service (retrieval), Decision
    Service (typed decisions) and Ollama (the only LLM calls anywhere in the six-service split)."""

    model_config = SettingsConfigDict(case_sensitive=False)

    documents_service_url: str = "http://documents-service:8080"
    ingestion_service_url: str = "http://ingestion-rag-service:8000"
    decision_service_url: str = "http://decision-service:8000"
    # Audit Service (service #3) is not built yet; question logging is best-effort and a no-op
    # until a URL is configured.
    audit_service_url: str | None = None

    ollama_base_url: str = Field(default="http://localhost:11434", validation_alias="OLLAMA_BASE_URL")
    ollama_chat_model: str = Field(default="qwen3:8b", validation_alias="OLLAMA_CHAT_MODEL")
    ollama_num_ctx: int = Field(default=8192, validation_alias="OLLAMA_NUM_CTX")
    ollama_connect_timeout_seconds: float = 2.0
    # CPU-only answers can take minutes; lower this on a GPU machine.
    ollama_read_timeout_seconds: float = Field(default=180.0, validation_alias="OLLAMA_READ_TIMEOUT_SECONDS")

    plan_temperature: float = 0.0
    answer_temperature: float = 0.2
    max_decisions: int = 6
    decision_pipeline_enabled: bool = Field(default=True, validation_alias="DECISION_PIPELINE_ENABLED")

    # Public /api/ask limits (token buckets, refilled per minute): per visitor IP, so one visitor
    # cannot flood an assistant; per assistant token, so a leaked embed cannot drain the org's
    # model capacity.
    ask_per_ip_per_minute: int = Field(default=10, validation_alias="ASK_RATE_LIMIT_PER_IP")
    ask_per_token_per_minute: int = Field(default=60, validation_alias="ASK_RATE_LIMIT_PER_TOKEN")
