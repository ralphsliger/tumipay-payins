package com.tumipay.api.payin;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.CreationProblem;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

final class CreationJsonReader {
  private static final int MAX_BYTES = 32768;
  private static final Set<String> NAMED_FIELDS =
      Set.of(
          "merchant_id",
          "client_order_id",
          "expected_amount",
          "asset_code",
          "network_code",
          "country_code",
          "webhook_url",
          "payer",
          "description",
          "expiration_minutes",
          "metadata",
          "payer.document_type",
          "payer.document_number",
          "payer.full_name",
          "payer.email",
          "payer.declared_wallet");
  private static final ObjectMapper JSON = strictMapper();

  private CreationJsonReader() {}

  static CreationDetails read(HttpServletRequest request) throws IOException {
    requireRepresentation(request);
    CreatePayInRequest body = parse(boundedBody(request));
    if (body == null) {
      throw CreationProblem.invalid("body");
    }
    return CreationRequestMapper.toDetails(body);
  }

  private static byte[] boundedBody(HttpServletRequest request) throws IOException {
    if (request.getContentLengthLong() > MAX_BYTES) {
      throw new PayInRequestProblem(413);
    }
    byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES);
    if (request.getInputStream().read() != -1) {
      throw new PayInRequestProblem(413);
    }
    return bytes;
  }

  private static CreatePayInRequest parse(byte[] bytes) {
    try {
      return JSON.readValue(bytes, CreatePayInRequest.class);
    } catch (JsonMappingException exception) {
      throw CreationProblem.invalid(field(exception));
    } catch (IOException exception) {
      throw CreationProblem.invalid("body");
    }
  }

  private static String field(JsonMappingException exception) {
    if (exception instanceof UnrecognizedPropertyException) {
      return "body";
    }
    List<String> names =
        exception.getPath().stream()
            .map(JsonMappingException.Reference::getFieldName)
            .filter(Objects::nonNull)
            .limit(2)
            .toList();
    String nested = String.join(".", names);
    if (NAMED_FIELDS.contains(nested)) {
      return nested;
    }
    if (!names.isEmpty() && NAMED_FIELDS.contains(names.getFirst())) {
      return names.getFirst();
    }
    return "body";
  }

  private static ObjectMapper strictMapper() {
    JsonFactory factory =
        JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(
                StreamReadConstraints.builder()
                    .maxNestingDepth(8)
                    .maxStringLength(MAX_BYTES)
                    .maxNameLength(128)
                    .maxNumberLength(80)
                    .build())
            .build();
    return JsonMapper.builder(factory)
        .visibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
        .visibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .defaultSetterInfo(JsonSetter.Value.forValueNulls(Nulls.FAIL))
        .withCoercionConfig(
            LogicalType.Textual,
            config -> {
              config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
              config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
              config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
            })
        .addModule(new StorableTextModule())
        .build();
  }

  private static void requireRepresentation(HttpServletRequest request) {
    String encoding = request.getHeader("Content-Encoding");
    if (encoding != null && !"identity".equalsIgnoreCase(encoding)) {
      throw new PayInRequestProblem(415);
    }
    try {
      MediaType type =
          MediaType.parseMediaType(
              request.getContentType() == null ? "" : request.getContentType());
      if (!"application".equalsIgnoreCase(type.getType())
          || !"json".equalsIgnoreCase(type.getSubtype())) {
        throw new PayInRequestProblem(415);
      }
      if (type.getCharset() != null && !StandardCharsets.UTF_8.equals(type.getCharset())) {
        throw new PayInRequestProblem(415);
      }
    } catch (InvalidMediaTypeException | UnsupportedCharsetException exception) {
      throw new PayInRequestProblem(415);
    }
  }
}
