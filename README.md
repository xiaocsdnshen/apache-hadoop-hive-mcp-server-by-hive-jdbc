# Apache Hive MCP Server

Model Context Protocol (MCP) Server for Apache Hadoop Hive — based on the open-source [Apache Hive JDBC Driver](https://hive.apache.org/).

## Purpose

This MCP server allows LLMs (like Claude Desktop / Claude Code) to query live Apache Hive data using natural language — no SQL required.

It wraps the standard [Apache Hive JDBC driver](https://mvnrepository.com/artifact/org.apache.hive/hive-jdbc) and exposes Hive tables and queries through the MCP protocol.

## Features

- **Read-only** — supports `SELECT` queries only
- **3 MCP tools**: `get_tables`, `get_columns`, `run_query`
- **Kerberos auto-renewal** — keytab-based login with periodic TGT renewal
- **YAML configuration** — simple, readable, no external tooling required
- **Dual transport** — stdio (local) and HTTP + SSE (remote deployment)
- **Log rotation** — automatic runtime rotation with configurable size and retention
- **Zero commercial dependencies** — 100% open-source Apache Hive JDBC

## Prerequisites

- Java 17+
- Maven 3.x
- HiveServer2 instance (Kerberos / LDAP / no-auth supported)

## Quick Start

```bash
# Build
git clone <repo-url>
cd apache-hadoop-hive-mcp-server-by-cdata
mvn clean install

# Copy and edit config
cp config.yaml.example config.yaml
vim config.yaml

# Run (stdio mode)
/path/to/java \
  --add-opens java.security.jgss/sun.security.krb5=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.jgss=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal.crypto=ALL-UNNAMED \
  -jar target/HiveMCP-jar-with-dependencies.jar config.yaml

# Or run as HTTP server (remote deployment)
/path/to/java \
  --add-opens java.security.jgss/sun.security.krb5=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.jgss=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal.crypto=ALL-UNNAMED \
  -jar target/HiveMCP-jar-with-dependencies.jar config.yaml --port 8080
```

> **JDK 17 note:** The `--add-opens` flags are required because Hive JDBC 3.1.3 internally accesses JDK-internal Kerberos APIs.

## Configuration (config.yaml)

```yaml
prefix: apachehive
serverName: ApacheHiveMCP
serverVersion: "1.0"

# Hive connection
jdbcUrl: "jdbc:hive2://host:10000/default;principal=hive/host@REALM"

# Kerberos (optional)
kerberos:
  enabled: true
  kdc: kdc-host
  realm: REALM
  keytabFile: "./keytabs/hive.service.keytab"
  principal: "hive/host@REALM"

# Tables to expose (wildcard supported — %.% = all databases, all tables)
tables: "%.%"

# Logging (optional)
logFile: "./logs/mcp.log"
logLevel: "info"        # debug | info | warn | error
logMaxSize: 50          # MB, auto-rotate when exceeded
logMaxFiles: 5          # backup files to retain
```

## Claude Desktop / Code Integration

### Stdio (same machine)

```json
{
  "mcpServers": {
    "hive": {
      "command": "/path/to/java",
      "args": [
        "--add-opens", "java.security.jgss/sun.security.krb5=ALL-UNNAMED",
        "--add-opens", "java.security.jgss/sun.security.jgss=ALL-UNNAMED",
        "--add-opens", "java.security.jgss/sun.security.krb5.internal=ALL-UNNAMED",
        "--add-opens", "java.security.jgss/sun.security.krb5.internal.crypto=ALL-UNNAMED",
        "-jar",
        "/path/to/HiveMCP-jar-with-dependencies.jar",
        "/path/to/config.yaml"
      ]
    }
  }
}
```

### HTTP (remote server)

```bash
# On the server
nohup /path/to/java \
  --add-opens java.security.jgss/sun.security.krb5=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.jgss=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal.crypto=ALL-UNNAMED \
  -jar HiveMCP-jar-with-dependencies.jar config.yaml --port 8090 &
```

```json
{
  "mcpServers": {
    "hive-mcp-http": {
      "type": "http",
      "url": "http://<server-ip>:8090/mcp"
    }
  }
}
```

## Available Tools

| Tool | Description |
|------|-------------|
| `{prefix}_get_tables` | List available tables |
| `{prefix}_get_columns` | List columns for a table |
| `{prefix}_run_query` | Execute a SELECT query |

All output is in CSV format.

## Quick Test

```bash
# Verify the server is reachable
curl http://server:8090/mcp

# Via MCP Inspector
npx @modelcontextprotocol/inspector /path/to/java \
  --add-opens java.security.jgss/sun.security.krb5=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.jgss=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal=ALL-UNNAMED \
  --add-opens java.security.jgss/sun.security.krb5.internal.crypto=ALL-UNNAMED \
  -jar HiveMCP-jar-with-dependencies.jar config.yaml
```

## Troubleshooting

| Problem | Fix |
|---------|-----|
| `Can't get Kerberos realm` | Add `--add-opens` JVM flags |
| `winutils.exe` error (Windows) | Set `HADOOP_HOME` pointing to winutils directory |
| `jdk.tools` dependency error | Already excluded in pom.xml |
| `No content to map due to end-of-input` | Normal — happens when running stdio mode without an MCP client |
| TGT expiry in HTTP mode | Server auto-renews every 4 hours via keytab |

## Dependencies

| Library | Version | Purpose |
|---------|---------|---------|
| Apache Hive JDBC | 3.1.3 | Hive driver |
| MCP SDK | 1.0.0 | MCP protocol |
| SnakeYAML | 2.2 | YAML config |
| Jetty | 12.0.16 | HTTP/SSE transport |
| SLF4J Simple | 2.0.16 | Logging |

## License

MIT License — see [LICENSE](./LICENSE) for details.

Originally forked from [CData's MCP Server](https://github.com/cdatasoftware/apache-hadoop-hive-mcp-server-by-cdata). The commercial CData JDBC driver has been replaced with the open-source Apache Hive JDBC driver.
