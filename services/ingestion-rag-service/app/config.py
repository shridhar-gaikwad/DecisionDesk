from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Env-driven config. Field names map to env vars of the same name (upper-cased) unless
    a validation_alias below points at a name already used elsewhere in the stack."""

    model_config = SettingsConfigDict(case_sensitive=False)

    database_url: str
    documents_service_url: str = "http://documents-service:8081"

    storage_dir: str = "/data/pdf-files"
    pdf_processing_concurrency: int = 1

    ollama_base_url: str = "http://ollama:11434"
    ollama_embedding_model: str = "nomic-embed-text"
    embedding_dimensions: int = 768
    embedding_document_prefix: str = "search_document: "
    embedding_query_prefix: str = "search_query: "
    embedding_batch_size: int = 16

    chunk_size_tokens: int = 500
    chunk_overlap_tokens: int = 80

    # Hybrid retrieval (vector + full-text, fused with Reciprocal Rank Fusion). top_k and
    # similarity_floor reuse the Java service's env var names since both tune the same behaviour.
    candidates_per_branch: int = 20
    rrf_k: int = 60
    top_k: int = Field(default=6, validation_alias="RAG_TOP_K")
    similarity_floor: float = Field(default=0.55, validation_alias="RAG_SIMILARITY_FLOOR")
