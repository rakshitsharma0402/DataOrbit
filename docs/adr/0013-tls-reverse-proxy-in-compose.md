# ADR-0013: TLS through a reverse proxy in the v2 Docker Compose package

- Status: Accepted
- Date: 2026-12-12
- Book references: [v2 engineering book](../book/v2/DataOrbit-v2-Engineering-Book.md) sections 6.11, 7.2, 7.3; Appendix A entry 73

## Context

V1 was safe without authentication or TLS only because it bound a loopback address for one trusted user (V1 limitation L1, handbook chapter 17). v2 has accounts and workspaces and is meant to be reached by other people, so passwords and session cookies cross the network.

## Decision

- The v2 Docker Compose package places a **reverse proxy with TLS** in front of the application. Browsers and clients talk only to the proxy; the backend listens only on the internal container network.
- Session cookies are `Secure` behind TLS, and HSTS is sent by the proxy.
- Running **without TLS is supported only on loopback**, for development, as V1 runs today. A non-loopback bind address without the proxy is refused at startup.
- The proxy and its configuration are chosen and pinned in M6, with documented certificate options (a provided certificate, or a locally generated one for a private network).

## Alternatives considered

- **TLS terminated in the Spring Boot application.** Workable, but certificate handling, HTTP/2 and static web files are simpler and better tested in a dedicated proxy, and the backend stays unchanged between direct and Compose runs.
- **No TLS, documented as "use a VPN".** Rejected: passwords would cross the network in clear text by default.

## Consequences

The Compose package has one more container. The loopback rule of V1 stays for direct runs.

## Verification

M6 deployment tests check that the backend port is not published by Compose, that HTTP is redirected to HTTPS, and that a non-loopback bind without the proxy fails startup.
