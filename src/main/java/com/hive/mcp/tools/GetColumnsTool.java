package com.hive.mcp.tools;

import com.hive.mcp.*;

import static com.hive.mcp.StringUtil.*;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class GetColumnsTool implements ITool {
  private Config config;
  private Logger logger = LoggerFactory.getLogger(GetColumnsTool.class);

  public GetColumnsTool(Config config) {
    this.config = config;
  }

  private McpSchema.Tool buildTool() throws Exception {
    McpSchema.JsonSchema schema = new JsonSchemaBuilder()
        .addString("catalog", "The catalog name")
        .addString("schema", "The schema name")
        .addString("table", "The table name")
        .required("table")
        .build();
    return McpSchema.Tool.builder()
        .name(config.getPrefix() + "_get_columns")
        .description(
            "Retrieves a list of fields, dimensions, or measures (as columns) for an object, entity or collection (table). Use the `" + config.getPrefix() + "_get_tables` tool to get a list of available tables. " +
            Constants.FORMAT_DESC)
        .inputSchema(schema)
        .build();
  }

  public void register(McpServer.SyncSpecification<?> mcp) throws Exception {
    mcp.toolCall(buildTool(), this::run);
  }

  @Override
  public McpSchema.CallToolResult run(McpSyncServerExchange exchange, CallToolRequest request) {
    String catalog = (String) request.arguments().get("catalog");
    String schema = (String) request.arguments().get("schema");
    String table = (String) request.arguments().get("table");

    this.logger.info("GetColumnsTool({}, {}, {})", catalog, schema, table);
    try {
      try (Connection cn = config.newConnection()) {
        String csv = columnsToCsv(cn, catalog, schema, table);

        List<McpSchema.Content> content = new ArrayList<>();
        content.add(new McpSchema.TextContent(
            new McpSchema.Annotations(List.of(McpSchema.Role.USER), 1.0), csv));
        return McpSchema.CallToolResult.builder().content(content).build();
      }
    } catch ( Exception ex ) {
      throw new RuntimeException("ERROR: " + ex.getMessage());
    }
  }

  private String columnsToCsv(Connection cn, String catalog, String schema, String table) throws SQLException {
    List<String[]> META_COLS = new ArrayList<String[]>();
    if (this.config.supportsMultipleCatalogs()) {
      META_COLS.add(new String[]{"TABLE_CAT", "Catalog"});
    }
    if (this.config.supportsMultipleSchemas()) {
      META_COLS.add(new String[]{"TABLE_SCHEM", "Schema"});
    }
    META_COLS.add(new String[] { "TABLE_NAME", "Table" });
    META_COLS.add(new String[] { "COLUMN_NAME", "Column" });
    META_COLS.add(new String[] { "TYPE_NAME", "DataType" });
    META_COLS.add(new String[] { "REMARKS", "Remarks" });
    DatabaseMetaData meta = cn.getMetaData();
    try (ResultSet rs = meta.getColumns(emptyNull(catalog), emptyNull(schema), table, null)) {
      return CsvUtils.resultSetToCsv(rs, META_COLS.toArray(new String[0][]));
    }
  }

}
