package com.hive.mcp;

import org.yaml.snakeyaml.Yaml;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Map;

/**
 * YAML 配置文件加载器。
 * 解析 config.yaml，返回结构化的配置数据。
 */
public class YamlConfigLoader {

  private Map<String, Object> data;

  @SuppressWarnings("unchecked")
  public void load(String filepath) throws IOException {
    Yaml yaml = new Yaml();
    try (FileInputStream fis = new FileInputStream(filepath)) {
      this.data = yaml.load(fis);
    }
  }

  public String getString(String key) {
    Object val = (this.data != null) ? this.data.get(key) : null;
    return (val != null) ? val.toString() : null;
  }

  @SuppressWarnings("unchecked")
  public Map<String, Object> getSection(String key) {
    Object val = (this.data != null) ? this.data.get(key) : null;
    if (val instanceof Map) {
      return (Map<String, Object>) val;
    }
    return null;
  }

  public boolean hasKey(String key) {
    return this.data != null && this.data.containsKey(key);
  }
}
