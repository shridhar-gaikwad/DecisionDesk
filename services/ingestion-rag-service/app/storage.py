"""Reads PDFs from the volume shared with Documents Service, as {storageDir}/{orgId}/{documentId}.pdf.
Ingestion only ever reads this volume; Documents Service writes/deletes."""

from pathlib import Path


class Storage:
    def __init__(self, storage_dir: str):
        self._root = Path(storage_dir).resolve()

    def read(self, relative_path: str) -> bytes:
        return self._resolve(relative_path).read_bytes()

    def _resolve(self, relative_path: str) -> Path:
        path = (self._root / relative_path).resolve()
        if self._root not in path.parents and path != self._root:
            raise ValueError("Path escapes the storage directory")
        return path
