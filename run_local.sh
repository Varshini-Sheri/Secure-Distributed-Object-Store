#!/bin/bash
# Local 5-node cluster driver for the Spring Boot build.
#
#   mvn clean package            # build the fat jar first (target/verdictfs.jar)
#   ./run_local.sh start         # launch 5 Spring Boot nodes on :5000-:5004
#   ./run_local.sh stop
#   ./run_local.sh put <file> <key>
#   ./run_local.sh get <key> <output>
#   ./run_local.sh status <key>
#   ./run_local.sh lie <n> <key>     # make node n Byzantine

URLS="http://localhost:5000,http://localhost:5001,http://localhost:5002,http://localhost:5003,http://localhost:5004"
export SERVER_URLS="$URLS" N=5 M=3
JAR=target/verdictfs.jar
PIDFILE=/tmp/verdictfs_pids

case "$1" in
  start)
    [ -f "$JAR" ] || { echo "Build first:  mvn clean package"; exit 1; }
    rm -f "$PIDFILE"
    for i in 0 1 2 3 4; do
      PORT=$((5000 + i))
      SERVER_ID=$i SERVER_PORT=$PORT N=5 M=3 F=1 SERVER_URLS="$URLS" DATA_DIR="./data/server$i" \
        java -jar "$JAR" > "/tmp/verdictfs_node$i.log" 2>&1 &
      echo $! >> "$PIDFILE"
    done
    echo "Started 5 Spring Boot nodes on :5000-:5004 (logs: /tmp/verdictfs_node*.log)"
    ;;
  stop)
    [ -f "$PIDFILE" ] && while read pid; do kill "$pid" 2>/dev/null; done < "$PIDFILE"
    rm -f "$PIDFILE"; echo "Stopped."
    ;;
  put)    java -Dloader.main=com.verdictfs.client.Cli -cp "$JAR" org.springframework.boot.loader.launch.PropertiesLauncher put "$2" "$3" ;;
  get)    java -Dloader.main=com.verdictfs.client.Cli -cp "$JAR" org.springframework.boot.loader.launch.PropertiesLauncher get "$2" "$3" ;;
  status) java -Dloader.main=com.verdictfs.client.Cli -cp "$JAR" org.springframework.boot.loader.launch.PropertiesLauncher status "$2" ;;
  lie)    curl -s -X POST "http://localhost:$((5000+$2))/lie/$3/chunk/0"; echo ;;
  *) echo "Usage: $0 {start|stop|put|get|status|lie}"; exit 1 ;;
esac
