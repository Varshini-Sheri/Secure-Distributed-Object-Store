#!/bin/bash
# deploy/demo_ec2.sh
#
# Runs the same kind of fault-tolerance checks as run_local.sh, but against
# a real 5-instance EC2 cluster: health-checks every node over its public
# IP, makes node 0 lie (Byzantine fault) via its REST API, and takes node 2
# offline (crash fault) via SSH + docker stop - then walks you through
# confirming the client still reconstructs the file correctly.
#
# Usage:
#   IPS="<ip0> <ip1> <ip2> <ip3> <ip4>" \
#   KEY=~/verdictfs-key.pem \
#   bash deploy/demo_ec2.sh
#
# Optional env vars:
#   SSH_USER   - default "ec2-user" (use "ubuntu" for Ubuntu AMIs)
#   KEY_NAME   - the stored key ("demo/chunk/0" default), matching whatever
#                key you used with the CLI's "put" command

set -euo pipefail

: "${IPS:?Set IPS to a space-separated list of 5 public IPs, e.g. IPS=\"1.2.3.4 ...\"}"
: "${KEY:?Set KEY to the path of your EC2 SSH private key (.pem file)}"
SSH_USER="${SSH_USER:-ec2-user}"
KEY_NAME="${KEY_NAME:-demo/chunk/0}"

read -r -a ip_arr <<< "$IPS"
if [ "${#ip_arr[@]}" -ne 5 ]; then
  echo "Expected 5 IPs in IPS, got ${#ip_arr[@]}" >&2
  exit 1
fi

echo "== 1. Health check every node =="
for i in "${!ip_arr[@]}"; do
  ip="${ip_arr[$i]}"
  echo -n "node $i @ $ip -> "
  curl -s --max-time 5 "http://$ip:5000/health" || echo "(unreachable)"
  echo
done

echo
echo "== 2. Byzantine fault: node 0 starts lying about key '$KEY_NAME' =="
curl -s -X POST "http://${ip_arr[0]}:5000/lie/$KEY_NAME"
echo
echo "node 0 now returns a corrupted fragment but still reports itself as stored."

echo
echo "== 3. Crash fault: taking node 2 offline via SSH =="
ssh -o StrictHostKeyChecking=accept-new -i "$KEY" "$SSH_USER@${ip_arr[2]}" \
  "sudo docker stop verdictfs"
echo "node 2 stopped."

echo
echo "== 4. Now confirm the client still reconstructs correctly =="
echo "From your own machine, run:"
echo
echo "  SERVER_URLS=\"http://${ip_arr[0]}:5000,http://${ip_arr[1]}:5000,http://${ip_arr[2]}:5000,http://${ip_arr[3]}:5000,http://${ip_arr[4]}:5000\" \\"
echo "    java -Dloader.main=com.verdictfs.client.Cli -cp target/verdictfs.jar \\"
echo "    org.springframework.boot.loader.launch.PropertiesLauncher get demo /tmp/demo_ec2.out"
echo
echo "The output should list node 0 as FAIL-lying and node 2 as offline, and"
echo "still reconstruct the file correctly from the remaining 3 nodes."

echo
read -r -p "Press Enter once you've confirmed the GET above, to restore node 2..." _

echo
echo "== 5. Restoring node 2 =="
ssh -o StrictHostKeyChecking=accept-new -i "$KEY" "$SSH_USER@${ip_arr[2]}" \
  "sudo docker start verdictfs"
echo "node 2 restarted."

echo
echo "== 6. Reset node 0's lie for key '$KEY_NAME' (optional cleanup) =="
curl -s -X POST "http://${ip_arr[0]}:5000/reset/$KEY_NAME"
echo
echo "Done."
