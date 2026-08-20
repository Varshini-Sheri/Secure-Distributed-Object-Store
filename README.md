# VerdictFS 

A Byzantine fault-tolerant distributed object store implementing the **AVID-FP**
protocol (Hendricks, Ganger, Reiter — PODC 2007), built with **Spring Boot**,
**Jackson**, and **Maven**. The cluster runs `n=5` servers; any `m=3` can
reconstruct a stored file, and the system tolerates `f=1` server acting
maliciously (returning corrupted data while pretending everything is fine).

Every node is a plain Spring Boot service exposing a REST API. All HTTP
calls - client to server, and server to server - are simple, blocking calls.


## Architecture

Three layers, from the inside out:

**Core (`core/`)** — pure math, no framework.
- `GF.java` — GF(2⁸) finite field arithmetic (the math erasure coding is built on).
- `ReedSolomon.java` — splits data into fragments and reconstructs it from a subset.
- `Fingerprint.java` — short fingerprints used to detect a tampered fragment.

**Protocol (`protocol/`)** — the AVID-FP logic, no HTTP involved.
- `Messages.java` — the core data shapes (`FPCC`, `Fragment`).
- `AvidFp.java` — builds and verifies fingerprints against fragments.

**Transport (`server/`, `client/`)** — the Spring Boot layer.
- `VerdictFsApplication` — the entry point that boots the server.
- `VerdictFsProperties` — reads node config from properties/env vars.
- `VerdictFsConfig` — wires up the beans (state, storage, HTTP client).
- `web/NodeController` — the REST endpoints, and the disperse/echo/ready/store
  state machine that drives them.
- `PeerBroadcaster` — sends echo/ready messages to the other 4 nodes in the
  background, so a slow or dead peer can't hold up a response to the client.
- `dto/` — plain Jackson objects for the JSON that goes over the wire.
- `ObjectStore` — saves each fragment to disk as JSON, so it survives a restart.
- `client/VerdictFsClient` + `client/Cli` — the command-line client that
  disperses and retrieves files.

## What the protocol actually does

1. **Split** the file into `n` fragments using erasure coding - any `m` of
   them are enough to rebuild the original file.
2. **Fingerprint** every fragment, so a tampered fragment can be detected
   later without needing the whole original file to compare against.
3. **Disperse**: each server checks its own fragment is legit, then the
   servers pass messages back and forth (echo, then ready) until enough of
   them agree before anyone commits to storing it.
4. **Retrieve**: the client asks all 5 servers for their fragment, checks
   each one against the fingerprint, throws out anything that doesn't match,
   and rebuilds the file from the first `m` fragments that pass.

## Build

```bash
./mvnw clean package        # macOS/Linux - no Maven install required
mvnw.cmd clean package      # Windows   - no Maven install required
```

`mvnw` / `mvnw.cmd` download the right Maven version automatically the first
time you run them, so all you need locally is a JDK 17+. If you already have
Maven installed, plain `mvn clean package` / `mvn test` work too.

## Run a local 5-node cluster

```bash
./run_local.sh start                    # starts 5 servers on :5000-:5004
./run_local.sh put ./myfile.txt myfile
./run_local.sh get myfile ./out.txt
./run_local.sh status myfile
./run_local.sh stop
```

Simulating a malicious server:

```bash
./run_local.sh lie 0 myfile             # node 0 starts lying about its fragment
./run_local.sh get myfile ./out.txt     # client catches it, rebuilds from the other 4
```

Or run it in Docker:

```bash
docker compose up --build
```

## Configuration

Set via `application.properties` or environment variables:

| Env var        | Meaning                              |
|----------------|---------------------------------------|
| `SERVER_ID`    | 0-based index of this node             |
| `SERVER_PORT`  | HTTP port                              |
| `N` `M` `F`    | server count / rebuild threshold / faults tolerated |
| `SERVER_URLS`  | all node URLs, including this one, in order |
| `DATA_DIR`     | where fragments are saved on disk      |

## Why n=5, m=3, f=1

Byzantine fault tolerance needs `n ≥ 3f + 1` servers to work - with `f=1`
that means at least 4, so 5 gives a little headroom. The voting thresholds
follow the same logic: 4 servers (`n-f`) have to echo before a node moves to
"ready," 2 servers (`f+1`) are enough to make others trust a "ready" they
haven't independently confirmed, and 3 (`2f+1`) have to agree before anyone
actually commits to storing the data.

