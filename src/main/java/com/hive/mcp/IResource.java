package com.hive.mcp;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;

public interface IResource {
  void register(McpServer.SyncSpecification<?> mcp, Table table);
  McpSchema.ReadResourceResult run(McpSyncServerExchange exchange, McpSchema.ReadResourceRequest request);
}
