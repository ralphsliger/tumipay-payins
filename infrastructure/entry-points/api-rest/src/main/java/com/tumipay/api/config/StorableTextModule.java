package com.tumipay.api.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.KeyDeserializer;
import com.fasterxml.jackson.databind.deser.std.StdScalarDeserializer;
import com.fasterxml.jackson.databind.deser.std.StringDeserializer;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.module.SimpleModule;
import java.io.IOException;
import java.io.Serial;

final class StorableTextModule extends SimpleModule {

  @Serial private static final long serialVersionUID = 1L;

  StorableTextModule() {
    addDeserializer(String.class, new StorableValue());
    addKeyDeserializer(String.class, new StorableKey());
  }

  static boolean isStorable(String value) {
    for (int index = 0; index < value.length(); index++) {
      char current = value.charAt(index);
      if (current == 0 || Character.isLowSurrogate(current)) {
        return false;
      }
      if (Character.isHighSurrogate(current)) {
        index++;
        if (index == value.length() || !Character.isLowSurrogate(value.charAt(index))) {
          return false;
        }
      }
    }
    return true;
  }

  private static final class StorableValue extends StdScalarDeserializer<String> {

    @Serial private static final long serialVersionUID = 1L;

    private StorableValue() {
      super(String.class);
    }

    @Override
    public String deserialize(JsonParser parser, DeserializationContext context)
        throws IOException {
      String value = StringDeserializer.instance.deserialize(parser, context);
      if (!isStorable(value)) {
        throw new InvalidFormatException(parser, "Unstorable text", value, String.class);
      }
      return value;
    }
  }

  private static final class StorableKey extends KeyDeserializer {

    @Override
    public Object deserializeKey(String key, DeserializationContext context) throws IOException {
      if (!isStorable(key)) {
        throw InvalidFormatException.from(
            context.getParser(), "Unstorable text", key, String.class);
      }
      return key;
    }
  }
}
