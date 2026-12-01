# Found during the refactor, not fixed

Problems are recorded here and fixed separately, with the owner's agreement.

| # | Where | What | How it was seen |
|---|---|---|---|
| 1 | `frontend/Dockerfile` | Docker warns `NoEmptyContinuation` (line 56); a future Docker version may reject it | `docker build` output |
| 2 | `backend/Dockerfile` | The header comment targets an image under 150 MB; the built image is 481 MB | `docker images` after the baseline build |
