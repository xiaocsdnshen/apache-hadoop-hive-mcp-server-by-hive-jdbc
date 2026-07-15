package com.hive.mcp;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.apache.hadoop.security.UserGroupInformation;

import static com.hive.mcp.StringUtil.isNullOrEmpty;

public class Config {
  private YamlConfigLoader yamlLoader = new YamlConfigLoader();
  private Properties sqlInfo = new Properties();
  private String defCatalog;
  private String defSchema;

  // SQL 方言信息键名（内部使用）
  private static final String ID_QUOTE_OPEN_CHAR = "IDENTIFIER_QUOTE_OPEN_CHAR";
  private static final String ID_QUOTE_CLOSE_CHAR = "IDENTIFIER_QUOTE_CLOSE_CHAR";
  private static final String SUPPORTS_MULTIPLE_CATALOGS = "SUPPORTS_MULTIPLE_CATALOGS";
  private static final String SUPPORTS_MULTIPLE_SCHEMAS = "SUPPORTS_MULTIPLE_SCHEMAS";

  // Kerberos 自动续票（只启动一次）
  private volatile boolean kerberosRenewalStarted = false;

  public void load(String filepath) throws IOException {
    yamlLoader.load(filepath);
  }

  public boolean validate(PrintStream errors) {
    boolean result = true;
    if (isNullOrEmpty(getPrefix())) {
      errors.println("The 'prefix' option is missing");
      result = false;
    }
    if (isNullOrEmpty(getJdbcUrl())) {
      errors.println("The 'jdbcUrl' option is missing");
      result = false;
    } else if (result && !verifyJdbcUrl(errors)) {
      result = false;
    }
    return result;
  }

  public String getServerName() {
    String name = this.yamlLoader.getString("serverName");
    return isNullOrEmpty(name) ? getPrefix() : name;
  }

  public String getServerVersion() {
    String version = this.yamlLoader.getString("serverVersion");
    return isNullOrEmpty(version) ? "1.0" : version;
  }

  public String getPrefix() {
    return this.yamlLoader.getString("prefix");
  }

  public String getMcpScheme() {
    return getPrefix() + "://";
  }

  public String getJdbcUrl() {
    return this.yamlLoader.getString("jdbcUrl");
  }

  public List<Table> getTables() throws SQLException {
    String tables = this.yamlLoader.getString("tables");
    if (isNullOrEmpty(tables)) {
      return new ArrayList<>();
    }
    List<Table> entries = Table.parseList(tables);
    return completeTableList(entries);
  }

  public String getIdentifierQuotes() {
    return this.sqlInfo.getProperty(ID_QUOTE_OPEN_CHAR)
        + this.sqlInfo.getProperty(ID_QUOTE_CLOSE_CHAR);
  }

  public boolean supportsMultipleCatalogs() {
    String val = this.sqlInfo.getProperty(SUPPORTS_MULTIPLE_CATALOGS);
    return val != null && val.equalsIgnoreCase("YES");
  }

  public boolean supportsMultipleSchemas() {
    String val = this.sqlInfo.getProperty(SUPPORTS_MULTIPLE_SCHEMAS);
    return val != null && val.equalsIgnoreCase("YES");
  }

  public String defaultCatalog() {
    return this.defCatalog;
  }

  public String defaultSchema() {
    return this.defSchema;
  }

  public String getLogFile() {
    return this.yamlLoader.getString("logFile");
  }

  public String getLogLevel() {
    return this.yamlLoader.getString("logLevel");
  }

  /**
   * 日志文件最大大小（MB），默认 50MB。超过后启动时自动轮转。
   */
  public int getLogMaxSize() {
    String s = this.yamlLoader.getString("logMaxSize");
    if (s != null) {
      try { return Integer.parseInt(s); } catch (NumberFormatException e) { }
    }
    return 50;
  }

  /**
   * 最多保留的日志备份数，默认 5。
   */
  public int getLogMaxFiles() {
    String s = this.yamlLoader.getString("logMaxFiles");
    if (s != null) {
      try { return Integer.parseInt(s); } catch (NumberFormatException e) { }
    }
    return 5;
  }

  public String quoteIdentifier(String id) {
    String open = this.sqlInfo.getProperty(ID_QUOTE_OPEN_CHAR);
    String close = this.sqlInfo.getProperty(ID_QUOTE_CLOSE_CHAR);
    return open + id + close;
  }

  /**
   * 创建新的 JDBC 连接。
   * 如果配置了 Kerberos，先设置系统属性并启动自动续票。
   */
  public Connection newConnection() throws SQLException {
    configureKerberos();
    return DriverManager.getConnection(getJdbcUrl());
  }

  /**
   * 配置 Kerberos 系统属性，并启动 TGT 自动续票线程。
   */
  private void configureKerberos() {
    Map<String, Object> kerberos = this.yamlLoader.getSection("kerberos");
    if (kerberos == null) {
      return;
    }
    Object enabled = kerberos.get("enabled");
    if (enabled == null || !Boolean.parseBoolean(enabled.toString())) {
      return;
    }

    String kdc = (String) kerberos.get("kdc");
    String realm = (String) kerberos.get("realm");
    String keytabFile = (String) kerberos.get("keytabFile");
    String principal = (String) kerberos.get("principal");

    if (kdc != null) {
      System.setProperty("java.security.krb5.kdc", kdc);
    }
    if (realm != null) {
      System.setProperty("java.security.krb5.realm", realm);
    }

    // JAAS 配置文件路径（与 keytab 同目录）
    if (keytabFile != null) {
      File keytabDir = new File(keytabFile).getParentFile();
      if (keytabDir != null) {
        File jaasFile = new File(keytabDir, "jaas.conf");
        if (jaasFile.exists()) {
          System.setProperty("java.security.auth.login.config", jaasFile.getAbsolutePath());
        }
      }
    }

    if (principal != null) {
      System.setProperty("javax.security.auth.useSubjectCredsOnly", "false");
    }

    // 启动 Kerberos 自动续票（仅一次）
    if (!kerberosRenewalStarted && keytabFile != null && principal != null) {
      startKerberosRenewal(principal, keytabFile);
    }
  }

  /**
   * 用 keytab 登录并启动定期 TGT 续票线程。
   * 每 4 小时检查一次，TGT 剩余不足 50% 时自动续期。
   */
  private synchronized void startKerberosRenewal(String principal, String keytabFile) {
    if (kerberosRenewalStarted) {
      return;
    }
    kerberosRenewalStarted = true;

    File keytab = new File(keytabFile);
    if (!keytab.exists()) {
      System.err.println("[Kerberos] keytab not found, skip auto-renewal: " + keytabFile);
      return;
    }

    try {
      // 初始登录
      UserGroupInformation.loginUserFromKeytab(principal, keytab.getAbsolutePath());
      System.err.println("[Kerberos] logged in as " + principal);

      // 每 4 小时检查并续期
      ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "kerberos-renewal");
        t.setDaemon(true);
        return t;
      });

      scheduler.scheduleWithFixedDelay(() -> {
        try {
          UserGroupInformation.getLoginUser().checkTGTAndReloginFromKeytab();
        } catch (IOException e) {
          System.err.println("[Kerberos] renewal failed: " + e.getMessage());
        }
      }, 4, 4, TimeUnit.HOURS);

      System.err.println("[Kerberos] auto-renewal scheduled every 4 hours");
    } catch (IOException e) {
      System.err.println("[Kerberos] login failed: " + e.getMessage());
    }
  }

  // ============ 验证方法 ============

  private boolean verifyJdbcUrl(PrintStream errors) {
    try {
      loadSqlInfo();
      return true;
    } catch (SQLException ex) {
      errors.println("Failed to open JDBC connection: " + ex.getMessage());
    }
    return false;
  }

  // ============ SQL 方言信息（替代 CData sys_sqlinfo）============

  private void loadSqlInfo() throws SQLException {
    try (Connection cn = newConnection()) {
      DatabaseMetaData meta = cn.getMetaData();

      // 标识符引号：用标准 JDBC API 获取（Hive 返回反引号 `）
      String quoteChar = meta.getIdentifierQuoteString();
      if (quoteChar == null || quoteChar.isEmpty() || " ".equals(quoteChar)) {
        quoteChar = "`";
      }
      this.sqlInfo.setProperty(ID_QUOTE_OPEN_CHAR, quoteChar);
      this.sqlInfo.setProperty(ID_QUOTE_CLOSE_CHAR, quoteChar);

      // Hive 不支持 catalog（无此概念），但支持 schema（database）
      this.sqlInfo.setProperty(SUPPORTS_MULTIPLE_CATALOGS, "NO");
      this.sqlInfo.setProperty(SUPPORTS_MULTIPLE_SCHEMAS, "YES");

      // 获取默认 schema（Hive 通常返回 "default"）
      retrieveDefaultCatalogAndSchema(cn);
    }
  }

  private void retrieveDefaultCatalogAndSchema(Connection cn) throws SQLException {
    DatabaseMetaData meta = cn.getMetaData();
    try (ResultSet rs = meta.getSchemas()) {
      if (rs.next()) {
        this.defCatalog = rs.getString("TABLE_CATALOG");
        this.defSchema = rs.getString("TABLE_SCHEM");
      }
    }
    if (this.defSchema == null) {
      this.defSchema = "default";
    }
  }

  // ============ 表列表补全 ============

  private List<Table> completeTableList(List<Table> list) throws SQLException {
    List<Table> result = new ArrayList<>();
    try (Connection cn = newConnection()) {
      DatabaseMetaData meta = cn.getMetaData();
      for (Table t : list) {
        addMatchingTables(t, meta, result);
      }
    }
    return result;
  }

  private void addMatchingTables(Table t, DatabaseMetaData meta, List<Table> result) throws SQLException {
    String catalog = t.hasCatalog() ? t.catalog() : null;
    String schema = t.hasSchema() ? t.schema() : null;
    String name = t.name();
    try (ResultSet rs = meta.getTables(catalog, schema, name, null)) {
      while (rs.next()) {
        catalog = rs.getString("TABLE_CAT");
        schema = rs.getString("TABLE_SCHEM");
        name = rs.getString("TABLE_NAME");
        result.add(new Table(catalog, schema, name));
      }
    }
  }
}
