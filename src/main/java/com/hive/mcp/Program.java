package com.hive.mcp;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import com.hive.mcp.resources.TableMetadataResource;
import com.hive.mcp.tools.GetColumnsTool;
import com.hive.mcp.tools.GetTablesTool;
import com.hive.mcp.tools.RunQueryTool;

import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;

import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.ee10.servlet.ServletContextHandler;
import org.eclipse.jetty.ee10.servlet.ServletHolder;

import tools.jackson.databind.json.JsonMapper;

public class Program {

  private Config config;
  private McpSyncServer mcpServer;
  private RotatingLogStream logStream;

  public void init(String configPath) throws Exception {
    this.config = new Config();
    this.config.load(configPath);

    if (!StringUtil.isNullOrEmpty(this.config.getLogFile())) {
      // 日志级别
      String level = this.config.getLogLevel();
      if (StringUtil.isNullOrEmpty(level)) {
        level = "debug";
      }
      System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", level);

      // 不设 slf4j-simple 的 logFile，自己接管文件写入和轮转
      this.logStream = new RotatingLogStream(
          new File(this.config.getLogFile()),
          (long) this.config.getLogMaxSize() * 1024 * 1024,
          this.config.getLogMaxFiles()
      );
      PrintStream ps = new PrintStream(this.logStream, true);
      System.setErr(ps);
      System.setOut(ps);
    }

    if (!this.config.validate(System.err)) {
      System.exit(-1);
    }
  }

  public void runStdio() throws Exception {
    McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(new JsonMapper());
    StdioServerTransportProvider transport = new StdioServerTransportProvider(jsonMapper);

    McpServer.SyncSpecification<?> spec =
        McpServer.sync(transport)
            .serverInfo(this.config.getServerName(), this.config.getServerVersion())
            .capabilities(
                McpSchema.ServerCapabilities.builder()
                    .tools(true)
                    .resources(false, true)
                    .build()
            );

    registerResources(spec);
    registerTools(spec);

    this.mcpServer = spec.build();

    Runtime.getRuntime().addShutdownHook(new Thread() {
      public void run() {
        synchronized (Program.this) {
          Program.this.notify();
        }
      }
    });
    synchronized (this) {
      this.wait();
      this.mcpServer.closeGracefully();
    }
  }

  public void runHttpServer(int port) throws Exception {
    McpJsonMapper jsonMapper = new JacksonMcpJsonMapper(new JsonMapper());

    HttpServletStreamableServerTransportProvider transport =
        HttpServletStreamableServerTransportProvider.builder()
            .jsonMapper(jsonMapper)
            .mcpEndpoint("/mcp")
            .build();

    McpServer.SyncSpecification<?> spec =
        McpServer.sync(transport)
            .serverInfo(this.config.getServerName(), this.config.getServerVersion())
            .capabilities(
                McpSchema.ServerCapabilities.builder()
                    .tools(true)
                    .resources(false, true)
                    .build()
            );

    registerResources(spec);
    registerTools(spec);

    this.mcpServer = spec.build();

    Server server = new Server(port);
    ServletContextHandler ctx = new ServletContextHandler(ServletContextHandler.SESSIONS);
    ctx.setContextPath("/");
    server.setHandler(ctx);

    ctx.addServlet(new ServletHolder(transport), "/*");

    server.start();
    System.err.println("MCP HTTP server started on port " + port);
    server.join();
  }

  public static void main(String[] args) throws Exception {
    if (args.length < 1) {
      System.err.println("Usage: <config-yaml-path> [--port <port>]");
      System.exit(-1);
    }

    String configPath = args[0];
    int httpPort = -1;

    for (int i = 1; i < args.length; i++) {
      if ("--port".equals(args[i]) && i + 1 < args.length) {
        httpPort = Integer.parseInt(args[i + 1]);
        i++;
      }
    }

    final Program p = new Program();
    p.init(configPath);

    if (httpPort > 0) {
      p.runHttpServer(httpPort);
    } else {
      p.runStdio();
    }
  }

  private void registerResources(McpServer.SyncSpecification<?> spec) throws SQLException {
    List<Table> tables = this.config.getTables();
    TableMetadataResource resource = new TableMetadataResource(this.config);
    for (Table r : tables) {
      resource.register(spec, r);
    }
  }

  private void registerTools(McpServer.SyncSpecification<?> spec) throws Exception {
    ITool[] tools = new ITool[] {
        new GetTablesTool(this.config),
        new GetColumnsTool(this.config),
        new RunQueryTool(this.config)
    };
    for (ITool tool : tools) {
      if (tool != null) {
        tool.register(spec);
      }
    }
  }

  // ============ 日志轮转 ============

  /**
   * 可运行时轮转的日志输出流。
   * 每次写入前检查文件大小，超过阈值自动轮转（mcp.log → mcp.1.log → mcp.2.log ...）。
   */
  private static class RotatingLogStream extends OutputStream {
    private final File logFile;
    private final long maxSize;
    private final int maxFiles;
    private FileOutputStream fos;
    private long bytesWritten;

    RotatingLogStream(File logFile, long maxSize, int maxFiles) throws IOException {
      this.logFile = logFile;
      this.maxSize = maxSize;
      this.maxFiles = maxFiles;
      openFile();
      startPeriodicCheck();
    }

    private void openFile() throws IOException {
      if (fos != null) {
        try { fos.close(); } catch (IOException ignored) {}
      }
      File parent = logFile.getParentFile();
      if (parent != null && !parent.exists()) {
        parent.mkdirs();
      }
      fos = new FileOutputStream(logFile, true);
      bytesWritten = logFile.length();
    }

    @Override
    public synchronized void write(int b) throws IOException {
      checkRotate();
      fos.write(b);
      bytesWritten++;
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) throws IOException {
      checkRotate();
      fos.write(b, off, len);
      bytesWritten += len;
    }

    @Override
    public synchronized void flush() throws IOException {
      fos.flush();
    }

    @Override
    public synchronized void close() throws IOException {
      fos.close();
    }

    private void checkRotate() throws IOException {
      if (bytesWritten >= maxSize) {
        rotate();
      }
    }

    private synchronized void rotate() throws IOException {
      fos.flush();
      fos.close();

      // 轮转：mcp.log → mcp.1.log, mcp.1.log → mcp.2.log, ...
      for (int i = maxFiles; i > 0; i--) {
        File oldFile = suffixFile(logFile, i);
        File newFile = suffixFile(logFile, i + 1);
        if (i == maxFiles) {
          if (newFile.exists()) newFile.delete();
        }
        if (oldFile.exists()) {
          oldFile.renameTo(newFile);
        }
      }
      File backup = suffixFile(logFile, 1);
      logFile.renameTo(backup);

      openFile(); // 打开新文件，bytesWritten 重置为 0
    }

    private void startPeriodicCheck() {
      ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "log-rotation");
        t.setDaemon(true);
        return t;
      });
      scheduler.scheduleWithFixedDelay(() -> {
        try {
          synchronized (RotatingLogStream.this) {
            if (logFile.exists() && logFile.length() >= maxSize) {
              rotate();
            }
          }
        } catch (Exception e) {
          // 轮转失败不抛异常，避免影响主流程
        }
      }, 30, 30, TimeUnit.MINUTES);
    }

    private static File suffixFile(File f, int n) {
      String name = f.getName();
      int dot = name.lastIndexOf('.');
      String base = dot > 0 ? name.substring(0, dot) : name;
      String ext = dot > 0 ? name.substring(dot) : "";
      return new File(f.getParent(), base + "." + n + ext);
    }
  }
}
