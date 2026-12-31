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
