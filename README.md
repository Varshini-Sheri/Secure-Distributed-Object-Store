# VerdictFS (Spring Boot)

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

## Deploying to AWS EC2

Each of the 5 nodes runs on its own EC2 instance and talks to the others
over their public IPs, instead of Docker Compose's internal network. Node
config (which one am I, and where are the others) is passed in as
environment variables, so nothing in the code changes between running
locally and running on real infrastructure - only the values.

### 1. Launch 5 EC2 instances

Any small instance type works (e.g. `t3.micro`/`t3.small`) - this project
is light on CPU/memory. Amazon Linux or Ubuntu both work; the setup script
detects which one it's on.

### 2. Create a security group

- Inbound: TCP **5000** from `0.0.0.0/0` (so nodes can reach each other and
  you can reach them from your machine), and SSH (**22**) from your IP.
- Outbound: allow all.

Attach this security group to all 5 instances.

### 3. Bootstrap each instance

SSH into each instance, get the project onto it (`git clone` your repo, or
`scp` the source over), `cd` into the project root, then run:

```bash
SERVER_ID=0 \
SERVER_URLS="http://<ip0>:5000,http://<ip1>:5000,http://<ip2>:5000,http://<ip3>:5000,http://<ip4>:5000" \
bash deploy/setup_ec2.sh
```

Repeat on the other 4 instances, incrementing `SERVER_ID` (0 through 4) and
using the **same** `SERVER_URLS` list (all 5 public IPs, same order) every
time. The script installs Docker if it's missing, builds the image from the
project's `Dockerfile`, and runs the node with `--restart unless-stopped`,
so it comes back up automatically after a reboot or crash.

### 4. Verify the cluster is up

From your own machine:

```bash
for ip in <ip0> <ip1> <ip2> <ip3> <ip4>; do
  echo -n "node @ $ip -> "
  curl -s "http://$ip:5000/health"
  echo
done
```

### 5. Use the CLI against the real cluster

Build the jar locally (`./mvnw clean package`), then point `SERVER_URLS` at
the public IPs instead of `localhost`:

```bash
export SERVER_URLS="http://<ip0>:5000,http://<ip1>:5000,http://<ip2>:5000,http://<ip3>:5000,http://<ip4>:5000"

java -Dloader.main=com.verdictfs.client.Cli -cp target/verdictfs.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher put ./myfile.txt demo
java -Dloader.main=com.verdictfs.client.Cli -cp target/verdictfs.jar \
  org.springframework.boot.loader.launch.PropertiesLauncher get demo /tmp/demo.out
```

### 6. Run the fault-tolerance demo against the real cluster

```bash
IPS="<ip0> <ip1> <ip2> <ip3> <ip4>" \
KEY=~/your-ec2-key.pem \
bash deploy/demo_ec2.sh
```

This health-checks every node, makes one lie about its fragment (Byzantine
fault) via its REST API, stops another node over SSH (crash fault), and
walks you through confirming the client still reconstructs the file
correctly with only 3 honest nodes responding.


