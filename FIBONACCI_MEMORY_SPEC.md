# Mamma-ui — Fibonacci-Spaced Retention & Ranking Spec (Pass 1)

**Status:** PASS 1 LOGIC IMPLEMENTED & UNIT-TESTED (`feat/fibonacci-memory-pass1`) — pending real golden-set DB benchmark before merge to `main`. Zero APK build.  
**Repo / Vault Scope:** `/root/Mamma-ui` (branched off `security/migration-3-4`, `main` untouched). Strictly isolated from `7-ui`.  
**Aligned With:** Mama Episode #176 (GL2 consultation, 2026-12-25).  
**Grounding Note:** Zero Fibonacci retention/decay code exists in live code today. Real `BioOrgans.kt:54` decay is exponential relaxation (`1f - exp(-0.02f * elapsedSec)` toward dopamine `0.50` / cortisol `0.22` / adrenaline `0.12`). Legacy `SAGE_v7.3_HARDENED` (`fibonacci_vfs`) placeholder hashes, `btree_gin_phi`, self-modification endpoints, and `hormonal_decay_factor = 0.618` are **explicitly NOT carried over**.

---

## 1. Non-Destructive Stage Table (Rehearsal + Ranking Weight Only)

**Invariant:** No delete path exists in this component's API. Row counts must remain invariant across simulated 365-day churn.

Stages & Fibonacci intervals (days):
- Stage `0`: `1` day (`inner_spiral`)
- Stage `1`: `2` days (`inner_spiral`)
- Stage `2`: `3` days (`inner_spiral`)
- Stage `3`: `5` days (`inner_spiral`)
- Stage `4`: `8` days (`inner_spiral`)
- Stage `5`: `13` days (`outer_sweep`)
- Stage `6`: `21` days (`outer_sweep`)
- Stage `7`: `34` days (`outer_sweep`)
- Stage `8`: `55` days (`outer_sweep`, **cap** — beyond 55 days stays at stage 8)

Rules:
- `inner_spiral` (stages 0–4) and `outer_sweep` (stages 5–8) are **labels only**. `outer_sweep` lowers baseline retrieval weight; items remain fully searchable and readable.
- **Rehearsal reminder (`due` flag):** Used for ranking and a Darren-visible due list. It does **not** force prompt injection; a due item must still match a query to enter context.
- **Stage advancement:** Advances **only** on an actual `retrieval_manifest`-logged inclusion or explicit `memory_read`/pin — **never** on bulk auto-inject dumps.
- **Pinned `VERIFIED` core items:** Exempt from `outer_sweep` demotion.

---

## 2. Provenance & Quarantine Gate (`MIGRATION_3_4_SECURITY` Absolute)

- Fibonacci weight **only** reorders items that already passed `MIGRATION_3_4_SECURITY` eligibility.
- Never promotes `PRESENTED_UNVERIFIED`, `LORE`, or `LEGACY_UNREVIEWED` into auto-inject-as-fact.
- Never touches quarantined rows (`is_quarantined = 1`).
- `TRANSCRIPT` remains strictly in its labeled raw block.

---

## 3. Separate Per-Vault Table (`memory_fibonacci_state`)

Planned as a dedicated migration after `MIGRATION_3_4_SECURITY` (never modifying existing v3/v4 tables or DSS v2):

```sql
CREATE TABLE IF NOT EXISTS `memory_fibonacci_state` (
    `memory_id` TEXT PRIMARY KEY NOT NULL,
    `stage` INTEGER NOT NULL DEFAULT 0 CHECK(`stage` BETWEEN 0 AND 8),
    `label` TEXT NOT NULL DEFAULT 'inner_spiral' CHECK(`label` IN ('inner_spiral','outer_sweep')),
    `last_reviewed_ms` INTEGER NOT NULL,
    `next_due_ms` INTEGER NOT NULL,
    `review_count` INTEGER NOT NULL DEFAULT 0,
    `updated_at_ms` INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS `index_memory_fibonacci_next_due_ms` ON `memory_fibonacci_state`(`next_due_ms`);
```

Manifest integration: each included item in `retrieval_manifest.included_items_json` adds `fib_stage` and `fib_weight` (hashes/IDs/scores only — never body text).

---

## 4. Endocrine Salience: DECOUPLED (OFF in Pass 1)

- **Pass 1 runs with endocrine weight = `0`** in both control and Fibonacci arms so Fibonacci is the **only** variable.
- Old thresholds (cortisol `0.85` evict, dopamine `0.90` pin, oxytocin `0.78` stabilize) are **rejected** — they do not map to real `BioOrgans.kt` baselines, and this component has no evict/pin side effects.
- Only if Pass 1 clears its pre-registered gate may a separate optional arm test a small, capped, default-OFF ranking weight (fully manifest-logged with raw `BioOrgans` snapshot + boost component).

---

## 5. Pre-Registered Acceptance Test (Pass / Fail Gate)

Before any code merge or APK build:
- **Metric:** **Recall@8** on a fixed golden query set.
- **Comparison:** Control ranking vs. Fibonacci arm.
- **Conditions:** Equal `PROMPT_CHAR_BUDGET_CHARS = 12_000`, endocrine **OFF** in both arms, disposable DB copy, simulated timestamps (no waiting 55 real days).
- **Pass bar:** **≥ +10 percentage points absolute Recall@8** over control.
- **Hard guardrails (all must be 0 violations):**
  1. Zero quarantined inclusions.
  2. Zero unverified items auto-injected as fact.
  3. Row counts 100% invariant after simulated 365 days of stage churn.
  4. 100% `retrieval_manifest` completeness (no body text).
- **Decision rule:** If Pass 1 does not clear ≥ +10 pp Recall@8, **Fibonacci stays out** — no second metric shopping.
