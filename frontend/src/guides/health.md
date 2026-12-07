# Application Health Endpoint: Template

[Download as PDF](/downloads/watchtower-health-endpoint.pdf) · [Download JSON Schema](/downloads/health-response.schema.json)

This document describes the JSON your application should return from its health endpoint so it can be shown on the Watchtower dashboard. It works with any language or framework. Only the JSON response matters.

## Format rules

- Return valid JSON with the header `Content-Type: application/json`.
- The 4 required fields must always be present: `schemaVersion`, `status`, `timestamp`, `app.name`.
- Optional fields: send them only if you can supply real values. Leave them out entirely rather than sending `null` or empty strings.
- Text fields: max 500 characters.
- Percent fields: number from 0 to 100.
- Other numbers: not negative.
- `requestCount` and `errorCount`: whole numbers.
- Dates: full ISO-8601 with a timezone, e.g. `2026-11-01T10:15:30Z` or `2026-11-01T16:15:30+06:00`.
- Overall `status` should reflect the worst dependency check.
- Validate your output against [`health-response.schema.json`](/downloads/health-response.schema.json) before going live.

> Note: the schema is slightly stricter than the dashboard. A bad optional value fails schema validation, while the dashboard would only show "not reported".

> Spring Boot teams: the stock `/actuator/health` output (`{"status":"UP"}`) does **not** match this format. You need a custom endpoint or a mapper.

## Template

JSON does not allow comments. This template uses `//` comments for explanation. **Delete all comment lines and fix any commas before returning it.**

```jsonc
{
  // ===== REQUIRED (always send these) =====
  "schemaVersion": "1.0",                    // must look like "1.x"
  "status": "UP",                            // UP | DEGRADED | DOWN
  "timestamp": "2026-11-01T10:15:30Z",       // when this response was generated, ISO-8601 with timezone
  "app": {
    "name": "Your App Name"                  // required, non-empty
    // ===== OPTIONAL app info (add a comma after "name" if you use any) =====
    // "description": "What the app does",
    // "environment": "production",
    // "version": "2.4.1",
    // "owner": "Team or person responsible",
    // "contact": "team@example.com",
    // "links": {
    //   "app": "https://...",
    //   "docs": "https://...",
    //   "runbook": "https://..."
    // }
  }

  // ===== OPTIONAL sections (add a comma after the "app" block if you use any) =====

  // "startedAt": "2026-10-28T06:00:00Z",    // when the process started

  // "build": {
  //   "commit": "a1b2c3d4e5f6",
  //   "branch": "main",
  //   "deployedAt": "2026-10-28T05:55:00Z"
  // },

  // "resources": {
  //   "cpu": {
  //     "processPercent": 23.5,              // 0-100
  //     "systemPercent": 61.0                // 0-100
  //   },
  //   "memory": {
  //     "usedMb": 1536,
  //     "limitMb": 2048,
  //     "usedPercent": 75.0                  // 0-100
  //   },
  //   "disk": {
  //     "path": "/data",
  //     "totalGb": 200,
  //     "freeGb": 38.4,
  //     "usedPercent": 80.8,                 // 0-100
  //     "minFreeGb": 20
  //   }
  // },

  // "checks": [                              // max 50 items; "name" is required per item
  //   {
  //     "name": "primary-database",
  //     "type": "db",                        // e.g. db, http, queue
  //     "status": "UP",                      // UP | DEGRADED | DOWN
  //     "latencyMs": 14,
  //     "message": "Connection pool healthy"
  //   }
  // ],

  // "traffic": {
  //   "windowMinutes": 5,
  //   "requestCount": 1840,                  // whole number
  //   "errorCount": 12,                      // whole number
  //   "avgLatencyMs": 130
  // }
}
```

## Minimal valid response

```json
{
  "schemaVersion": "1.0",
  "status": "UP",
  "timestamp": "2026-11-01T10:15:30Z",
  "app": { "name": "Your App Name" }
}
```

## Field reference

### Required

| Field | Type | Meaning |
|---|---|---|
| `schemaVersion` | string, `1.x` | Format version, e.g. `"1.0"` |
| `status` | `UP` / `DEGRADED` / `DOWN` | Overall health |
| `timestamp` | ISO datetime with timezone | When this response was generated |
| `app.name` | string | Display name of the app |

### Optional

| Field | Meaning |
|---|---|
| `app.description` | What the app does |
| `app.environment` | e.g. `production`, `staging` |
| `app.version` | Release version |
| `app.owner` | Team or person responsible |
| `app.contact` | How to reach the owner |
| `app.links.app` / `docs` / `runbook` | Useful URLs |
| `startedAt` | When the process started (used for uptime) |
| `build.commit` / `branch` / `deployedAt` | Deployed build info |
| `resources.cpu.processPercent` / `systemPercent` | CPU of the app process / whole machine (0-100) |
| `resources.memory.usedMb` / `limitMb` / `usedPercent` | Memory usage |
| `resources.disk.path` / `totalGb` / `freeGb` / `usedPercent` / `minFreeGb` | Disk usage and the free-space threshold considered healthy |
| `checks[].name` | Required per check. Name of the dependency, e.g. `primary-database` |
| `checks[].type` | Kind of check, e.g. `db`, `http`, `queue` |
| `checks[].status` | `UP` / `DEGRADED` / `DOWN` for that dependency |
| `checks[].latencyMs` | How long the check took |
| `checks[].message` | Human-readable detail |
| `traffic.windowMinutes` | Time window the numbers cover |
| `traffic.requestCount` / `errorCount` | Requests and failures in that window |
| `traffic.avgLatencyMs` | Average response time in that window |

## Computing derived values

- `memory.usedPercent` = `usedMb / limitMb * 100`
- `disk.usedPercent` = `(totalGb - freeGb) / totalGb * 100`
- `traffic` values cover only the last `windowMinutes`, not the app's lifetime.
- `startedAt` is when the process started, which can be slightly later than `build.deployedAt`.
