# CV Extraction Accuracy Benchmark

Run repeatable accuracy evaluations against synthetic failure-mode fixtures or your own local anonymized CV corpus (never commit real candidate CVs to git).

## Synthetic Fixtures

```bash
cd ai-service
python -m evals.cv_extraction_benchmark --synthetic --json-out eval-report.json
```

## Real Anonymized Corpus

Place `<name>.pdf` or `<name>.docx` files in a local folder outside git, optionally alongside:
- `<name>.expected.txt` — ground-truth text for CER/WER
- `<name>.tokens.json` — critical scoring tokens and reading-order anchors:

```json
{
  "critical_tokens": ["Java", "Spring Boot", "PostgreSQL", "BSc Computer Science"],
  "ordered_anchors": ["Skills", "Experience"]
}
```

Then run:

```bash
python -m evals.cv_extraction_benchmark --corpus ../local-cv-evals --json-out eval-report.json
```
