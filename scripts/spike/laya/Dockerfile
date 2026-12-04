# Laya System 1 runtime for the spike. Package and command names follow the
# assessment plan (pip install "laya[serve]", then laya-serve); the spike confirms them.
FROM python:3.12-slim
RUN pip install --no-cache-dir "laya[serve]"
COPY entrypoint.sh /entrypoint.sh
EXPOSE 8000
ENTRYPOINT ["sh", "/entrypoint.sh"]
