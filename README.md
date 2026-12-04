# Feature Flag & A/B Bucketing Service

A lightweight, multi-language feature flag and A/B experimentation system built with **Lua**, **Java**, and **Python**. It enables controlled feature rollouts, consistent user variant assignments, and statistical experiment analysis without redeploying core application code.

## Why This Exists
Shipping new features to 100% of users at once carries risk. This project separates experimentation into three focused responsibilities:
1. **Controlled Rollouts:** Enable or disable features by percentage or user allowlist.
2. **Consistent A/B Bucketing:** Assign each user deterministically to Variant A (Control) or Variant B (Treatment) so they see the same behavior on every visit.
3. **Data-Backed Decisions:** Measure conversion outcomes across variants to verify whether changes produce a statistically meaningful improvement.

## Architecture & Language Roles

| Component | Language | Responsibility |
| :--- | :--- | :--- |
| **Bucketing Engine** | **Lua** | Evaluates rollout percentages, user overrides, and deterministic hashing rules. |
| **Flag Serving Layer** | **Java** | Serves low-latency flag lookups to client requests and logs impression/conversion events. |
| **Experiment Analyzer** | **Python** | Processes event logs, calculates conversion rates, and checks statistical significance. |

## How It Works
1. **Request:** A client application asks the **Java** service which variant a `user_id` should receive for a given `flag_key`.
2. **Evaluation:** **Java** invokes the **Lua** bucketing script, which hashes `(flag_key + user_id)` into a consistent bucket (`0–99`) and returns the assigned variant.
3. **Logging:** **Java** records the exposure and subsequent user action (e.g., click or sign-up) into a structured event log.
4. **Analysis:** **Python** reads the event log to compare Variant A vs. Variant B performance and outputs a summary report.

## Project Structure
```text
├── lua/
│   └── bucketing.lua        # Deterministic hashing and rollout rules
├── java/
│   └── FlagService.java     # HTTP/CLI serving layer and event logger
├── python/
│   └── analyze.py           # Conversion rate and significance calculator
├── data/
│   └── sample_events.csv    # Sample log data for local testing
└── README.md