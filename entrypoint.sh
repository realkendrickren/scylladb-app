#!/bin/bash
# entrypoint.sh

# Exit immediately if a command exits with a non-zero status.
set -e

# Use environment variables defined in docker-compose.yml and application.properties
# Take the first host from the comma-separated list for the availability check.
TARGET_HOST=$(echo "${SCYLLADB_SERVERS}" | cut -d, -f1)
TARGET_PORT=${SCYLLADB_PORT:-9042}
TIMEOUT=90

echo "Checking for ScyllaDB availability at ${TARGET_HOST}:${TARGET_PORT}..."

for i in $(seq $TIMEOUT); do
  # We use bash's built-in /dev/tcp for checking the connection without needing extra tools like netcat.
  # The `timeout` command ensures we don't wait forever on a single check.
  timeout 1 bash -c "cat < /dev/null > /dev/tcp/${TARGET_HOST}/${TARGET_PORT}" &>/dev/null && echo "ScyllaDB is up!" && break
  echo "ScyllaDB is not yet available. Retrying in 1 second... ($i/$TIMEOUT)"
  sleep 1
done

# Once the database is available, execute the main application command.
# The `exec` command replaces the shell process with the Java process,
# which is important for proper signal handling (e.g., for `docker stop`).
echo "Starting Spring Boot application..."
exec java -jar app.jar