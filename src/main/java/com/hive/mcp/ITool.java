package com.hive.mcp;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;

public interface ITool {
  void register(McpServer.SyncSpecification<?> mcp) throws Exception;
  McpSchema.CallToolResult run(McpSyncServerExchange exchange, McpSchema.CallToolRequest request);
}
