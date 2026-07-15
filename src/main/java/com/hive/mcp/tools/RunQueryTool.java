package com.hive.mcp.tools;

import com.hive.mcp.*;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class RunQueryTool implements ITool {
  private Config config;
  private Logger logger = LoggerFactory.getLogger(RunQueryTool.class);

  public RunQueryTool(Config config) {
    this.config = config;
  }

  private McpSchema.Tool buildTool() throws Exception {
    String quotes = this.config.getIdentifierQuotes();
    String prefix = this.config.getPrefix();
    String description = "The SELECT statement to execute. "
        + "Use the `" + prefix + "_get_tables` tool to get a list of available tables, "
        + "and the `" + prefix + "_get_columns` tool to list table columns. "
        + "The SQL dialect is mostly based around SQL-92. "
        + "Identifiers should be quoted using `" + quotes + "` characters. "
        + "Valid clauses: FROM, INNER JOIN, LEFT JOIN, GROUP BY, ORDER BY, LIMIT/OFFSET. "
        + Constants.FORMAT_DESC;

    McpSchema.JsonSchema schema = new JsonSchemaBuilder()
        .addString("sql", description)
        .build();
    return McpSchema.Tool.builder()
        .name(prefix + "_run_query")
        .description("Execute a SQL SELECT statement.")
        .inputSchema(schema)
        .build();
  }

  @Override
  public void register(McpServer.SyncSpecification<?> mcp) throws Exception {
    mcp.toolCall(buildTool(), this::run);
  }

  @Override
  public McpSchema.CallToolResult run(McpSyncServerExchange exchange, CallToolRequest request) {
    String sql = (String) request.arguments().get("sql");
    this.logger.info("RunQueryTool({})", sql);
    try {
      try (Connection cn = config.newConnection()) {
        String csv = queryToCsv(cn, sql);

        List<McpSchema.Content> content = new ArrayList<>();
        content.add(new McpSchema.TextContent(
            new McpSchema.Annotations(List.of(McpSchema.Role.USER), 1.0), csv));
        return McpSchema.CallToolResult.builder().content(content).build();
      }
    } catch ( Exception ex ) {
      throw new RuntimeException("ERROR: " + ex.getMessage());
    }
  }

  private String queryToCsv(Connection cn, String sql) throws SQLException {
    try (Statement st = cn.createStatement()) {
      return CsvUtils.resultSetToCsv(st.executeQuery(sql));
    }
  }

}
