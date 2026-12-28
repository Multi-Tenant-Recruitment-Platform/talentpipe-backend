# TalentPipe AI Service (`ai-service`)

Stateless Python 3.12 + FastAPI microservice powering CV text extraction and Gemini text embeddings over TalentPipe's internal Docker network.

## Endpoints

- `GET /health` — Docker readiness check.
- `POST /api/v1/extract` — Accepts `multipart/form-data` (`file` <= 5 MB) for Canva/LaTeX/standard PDFs (`pymupdf4llm`) and `.docx` (`python-docx`) with NFKC ligature repair and PUA icon cleanup.
- `POST /api/v1/embed` — Returns a unit-length embedding of a CV or a job (`{ text, kind }`, `kind` is `cv` or `job`). CV text has names and contact details masked first. All attempts together stay within `LLM_TIMEOUT_SECONDS`; `502` when they fail.

## Local Development

```bash
cd ai-service
python -m venv .venv
.\.venv\Scripts\activate
pip install -r requirements-dev.txt
pytest --cov=app
ruff check app tests
uvicorn app.main:app --host 0.0.0.0 --port 8000
```
