#!/bin/bash
# deploy/setup_ec2.sh
#
# Bootstraps ONE EC2 instance as a single VerdictFS node, running in Docker.
# Run this on each of your 5 EC2 instances (via SSH), with a different
# SERVER_ID (0-4) each time and the SAME SERVER_URLS list (all 5 public IPs,
# in the same order, on every instance).
#
# Why Docker instead of installing a JDK + running the jar directly: the
# project already has a working Dockerfile, so this reuses it instead of
# maintaining two separate deployment paths. Docker's own --restart flag
# handles "start on boot" / "restart after a crash" without needing a
# separate systemd unit file.
#
# Usage (run ON the instance, from the project root):
#
#   SERVER_ID=0 \
#   SERVER_URLS="http://<ip0>:5000,http://<ip1>:5000,http://<ip2>:5000,http://<ip3>:5000,http://<ip4>:5000" \
#   bash deploy/setup_ec2.sh
#
# Optional env vars:
#   N, M, F              - defaults 5, 3, 1 (matches the project defaults)
#   IMAGE_NAME            - default "verdictfs:latest"
#   PEER_CONNECT_TIMEOUT_SECONDS, PEER_READ_TIMEOUT_SECONDS
#                          - defaults 5, 10 (bump these if nodes are spread
#                            across regions/AZs with higher latency)

set -euo pipefail

: "${SERVER_ID:?SERVER_ID must be set (0-4) - which node is this instance?}"
: "${SERVER_URLS:?SERVER_URLS must be set to all 5 node URLs, comma-separated, same order on every instance}"

N="${N:-5}"
M="${M:-3}"
F="${F:-1}"
IMAGE_NAME="${IMAGE_NAME:-verdictfs:latest}"
PEER_CONNECT_TIMEOUT_SECONDS="${PEER_CONNECT_TIMEOUT_SECONDS:-5}"
PEER_READ_TIMEOUT_SECONDS="${PEER_READ_TIMEOUT_SECONDS:-10}"

echo "== VerdictFS EC2 setup: node $SERVER_ID =="

# ---- 1. Install Docker if it isn't already present ----
if ! command -v docker >/dev/null 2>&1; then
  echo "-- Docker not found, installing --"
  if [ -f /etc/os-release ] && grep -qi "amazon linux" /etc/os-release; then
    sudo yum update -y
    sudo yum install -y docker
    sudo systemctl enable --now docker
  elif [ -f /etc/os-release ] && grep -qiE "ubuntu|debian" /etc/os-release; then
    sudo apt-get update -y
    sudo apt-get install -y ca-certificates curl gnupg
    sudo install -m 0755 -d /etc/apt/keyrings
    curl -fsSL https://download.docker.com/linux/ubuntu/gpg | sudo gpg --dearmor -o /etc/apt/keyrings/docker.gpg
    echo \
      "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] https://download.docker.com/linux/ubuntu \
      $(. /etc/os-release && echo "$VERSION_CODENAME") stable" | \
      sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
    sudo apt-get update -y
    sudo apt-get install -y docker-ce docker-ce-cli containerd.io
    sudo systemctl enable --now docker
  else
    echo "Unrecognized OS - install Docker manually, then re-run this script." >&2
    exit 1
  fi
  sudo usermod -aG docker "$USER" || true
  echo "-- Docker installed --"
fi

# ---- 2. Build the image from the Dockerfile in the current directory ----
# Run this script from the project root (where the Dockerfile lives), e.g.
# after "git clone <your-repo>" and "cd" into it on the instance.
if [ ! -f ./Dockerfile ]; then
  echo "No Dockerfile in the current directory. cd into the project root" >&2
  echo "(where Dockerfile, pom.xml, and src/ live) before running this script." >&2
  exit 1
fi

echo "-- Building image $IMAGE_NAME (this can take a couple of minutes on a small instance) --"
sudo docker build -t "$IMAGE_NAME" .

# ---- 3. Stop/remove any previous instance of this node ----
sudo docker rm -f verdictfs 2>/dev/null || true

# ---- 4. Run the node ----
# --restart unless-stopped: survives instance reboots and container crashes,
# but respects an explicit "docker stop" (used by deploy/demo_ec2.sh to
# simulate a crash fault) without immediately restarting itself.
sudo docker run -d \
  --name verdictfs \
  --restart unless-stopped \
  -p 5000:5000 \
  -e SERVER_ID="$SERVER_ID" \
  -e SERVER_PORT=5000 \
  -e N="$N" -e M="$M" -e F="$F" \
  -e DATA_DIR=/app/data \
  -e SERVER_URLS="$SERVER_URLS" \
  -e PEER_CONNECT_TIMEOUT_SECONDS="$PEER_CONNECT_TIMEOUT_SECONDS" \
  -e PEER_READ_TIMEOUT_SECONDS="$PEER_READ_TIMEOUT_SECONDS" \
  -v verdictfs_data:/app/data \
  "$IMAGE_NAME"

echo
echo "== Node $SERVER_ID is starting =="
echo "Check locally on this instance with:  curl http://localhost:5000/health"
echo "Check from your machine with:         curl http://<this instance's public IP>:5000/health"
