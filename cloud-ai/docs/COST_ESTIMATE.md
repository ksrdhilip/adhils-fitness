# Cost estimate

Reproduce with `python -m tools.cost_simulation`. Input sizes come from the real prompts; **answer and thinking lengths are assumptions**, because nothing has
run against Gemini. Replace them with `/api/v1/ai/usage` after two weeks.

Prices checked 2026-12-31: `gemini-helium` $1.50 per million input tokens, $7.50 per million output tokens including thinking.
One photo at high resolution is 1,120 tokens ($0.0017).

Synthetic month of 30 days: 3 photos, 5 questions and 1 workout a day, 4 weekly reviews.

| Per month (USD) | Requests | Food | Chat | Workout | Progress | **Total** |
|---|---:|---:|---:|---:|---:|---:|
| Expected | 274 | 1.12 | 0.28 | 0.45 | 0.04 | **1.89** |
| Conservative (longer answers, about twice the thinking) | 274 | 1.86 | 0.53 | 0.80 | 0.07 | **3.27** |
| High usage (conservative, twice the requests) | 548 | 3.72 | 1.06 | 1.60 | 0.15 | **6.54** |

The planned usage fits. **High usage doesn't:** requests stop at $4.75, around day 22, until the next month. Photos are the largest part, and thinking is much of that.
If real usage gets close: `THINKING_FOOD=minimal` first, then lower `DAILY_LIMIT_FOOD`.

A running request holds its maximum (food about $0.05, workout $0.05, chat $0.01), so the last cents before the limit may be refused although they look available.

## Infrastructure

| Service | Monthly use | Free allowance | Cost |
|---|---|---|---|
| Cloud Run | about 3,000 vCPU-seconds and 1,500 GiB-seconds | 180,000 and 360,000 | $0 |
| Firestore | about 50 reads and 50 writes a day | 50,000 and 20,000 a day | $0 |
| Secret Manager, Artifact Registry, Cloud Build, logs | 2 secrets, 3 images, a few builds | small allowances | expected $0 to a few cents; not verified |

Free allowances are per billing account and assume it isn't used for much else.

## Why Google's invoice can differ

- This service estimates from published prices and reported usage. Google rounds, taxes and converts currency on its own.
- Uncertain requests count in full here, even if Google didn't charge them, so this side usually shows more.
- Google's usage data arrives late, and its spend cap can react about 10 minutes late.
- Other uses of the same API key, and infrastructure, aren't in this budget at all. Use a separate project and key.
- The month here changes at midnight Pacific time; Google doesn't state the time zone of its cap.
