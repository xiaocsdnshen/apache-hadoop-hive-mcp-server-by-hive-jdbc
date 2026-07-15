package com.hive.mcp.tests;

import com.hive.mcp.JsonSchemaBuilder;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.Assert;
import org.junit.Test;

import java.util.List;
import java.util.Map;

public class JsonSchemaBuilderTests {

  @Test
  public void simpleStringProperty() {
    JsonSchemaBuilder builder = new JsonSchemaBuilder();
    builder.addString("myprop", "my desc");
    McpSchema.JsonSchema result = builder.build();

    Assert.assertEquals(JsonSchemaBuilder.OBJECT, result.type());
    Map<String, Object> props = result.properties();
    Map<String, Object> myprop = (Map<String, Object>) props.get("myprop");
    Assert.assertEquals(JsonSchemaBuilder.STRING, myprop.get("type"));
    Assert.assertEquals("my desc", myprop.get("description"));
  }

  @Test
  public void simpleObjectProperty() {
    JsonSchemaBuilder builder = new JsonSchemaBuilder();
    builder.addObject("myprop", "my desc");
    McpSchema.JsonSchema result = builder.build();

    Assert.assertEquals(JsonSchemaBuilder.OBJECT, result.type());
    Map<String, Object> props = result.properties();
    Map<String, Object> myprop = (Map<String, Object>) props.get("myprop");
    Assert.assertEquals(JsonSchemaBuilder.OBJECT, myprop.get("type"));
    Assert.assertEquals("my desc", myprop.get("description"));
  }

  @Test
  public void requiredProperty() {
    JsonSchemaBuilder builder = new JsonSchemaBuilder();
    builder.addString("table", "The table name");
    builder.required("table");
    McpSchema.JsonSchema result = builder.build();

    List<String> required = result.required();
    Assert.assertEquals(1, required.size());
    Assert.assertEquals("table", required.get(0));
  }
}
