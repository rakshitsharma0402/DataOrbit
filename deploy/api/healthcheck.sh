#!/bin/bash
# Container health: the readiness probe answers UP. The image has no HTTP client, so bash's /dev/tcp
# sends one plain request on the container's own network namespace.
exec 3<>/dev/tcp/127.0.0.1/8080 || exit 1
printf 'GET /actuator/health/readiness HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
grep -q '"status":"UP"' <&3
