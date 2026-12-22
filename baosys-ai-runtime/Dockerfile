FROM python:3.12-slim AS base

ARG USE_CN_MIRRORS=true

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    UV_SYSTEM_PYTHON=1 \
    AI_RUNTIME_HOST=0.0.0.0 \
    AI_RUNTIME_PORT=9093

WORKDIR /app

RUN if [ "${USE_CN_MIRRORS}" = "true" ]; then \
      pip install --no-cache-dir -i https://mirrors.aliyun.com/pypi/simple --trusted-host mirrors.aliyun.com uv; \
    else \
      pip install --no-cache-dir uv; \
    fi

COPY pyproject.toml ./
COPY app ./app

RUN if [ "${USE_CN_MIRRORS}" = "true" ]; then \
      UV_DEFAULT_INDEX=https://mirrors.aliyun.com/pypi/simple uv pip install --no-cache .; \
    else \
      uv pip install --no-cache .; \
    fi

RUN useradd --create-home --shell /usr/sbin/nologin appuser && \
    chown -R appuser:appuser /app

USER appuser

EXPOSE 9093

HEALTHCHECK --interval=15s --timeout=5s --start-period=15s --retries=3 \
    CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:9093/health', timeout=3)" || exit 1

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "9093"]
