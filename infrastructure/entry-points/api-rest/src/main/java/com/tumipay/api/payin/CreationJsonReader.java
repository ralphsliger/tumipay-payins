package com.tumipay.api.payin;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.CreationProblem;
import com.tumipay.model.creation.PayerDetails;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

final class CreationJsonReader {
  private static final int MAX_BYTES = 32768;
  private static final Set<String> ROOT_FIELDS =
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
          "metadata");
  private static final Set<String> PAYER_FIELDS =
      Set.of("document_type", "document_number", "full_name", "email", "declared_wallet");
  private static final ObjectMapper JSON =
      new ObjectMapper(
          JsonFactory.builder()
              .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
              .streamReadConstraints(
                  StreamReadConstraints.builder()
                      .maxNestingDepth(8)
                      .maxStringLength(MAX_BYTES)
                      .maxNameLength(128)
                      .maxNumberLength(80)
                      .build())
              .build());

  private CreationJsonReader() {}

  static CreationDetails read(HttpServletRequest request) throws IOException {
    requireRepresentation(request);
    if (request.getContentLengthLong() > MAX_BYTES) {
      throw new PayInRequestProblem(413);
    }
    byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES);
    if (request.getInputStream().read() != -1) {
      throw new PayInRequestProblem(413);
    }
    try (JsonParser parser = JSON.createParser(bytes)) {
      JsonNode root = JSON.readTree(parser);
      if (parser.nextToken() != null) {
        throw CreationProblem.invalid("body");
      }
      if (root == null) {
        throw CreationProblem.invalid("body");
      }
      requireStorableText(root);
      return details(root);
    } catch (JacksonException | IllegalArgumentException exception) {
      throw CreationProblem.invalid("body");
    }
  }

  private static void requireStorableText(JsonNode node) {
    Iterator<String> names = node.fieldNames();
    while (names.hasNext()) {
      requireStorableText(names.next());
    }
    if (node.isTextual()) {
      requireStorableText(node.textValue());
    }
    for (JsonNode child : node) {
      requireStorableText(child);
    }
  }

  private static void requireStorableText(String value) {
    for (int index = 0; index < value.length(); index++) {
      char current = value.charAt(index);
      if (current == 0 || Character.isLowSurrogate(current)) {
        throw CreationProblem.invalid("body");
      }
      if (Character.isHighSurrogate(current)) {
        index++;
        if (index == value.length() || !Character.isLowSurrogate(value.charAt(index))) {
          throw CreationProblem.invalid("body");
        }
      }
    }
  }

  private static CreationDetails details(JsonNode root) {
    requireObject(root, ROOT_FIELDS, "body");
    return new CreationDetails(
        PayInRequestValues.identifier(text(root, "merchant_id"), "merchant_id"),
        text(root, "client_order_id"),
        amount(root),
        text(root, "asset_code"),
        text(root, "network_code"),
        text(root, "country_code"),
        URI.create(text(root, "webhook_url")),
        payer(root.get("payer")),
        root.has("description") ? text(root, "description") : "",
        expiration(root),
        metadata(root));
  }

  private static MinorUnits amount(JsonNode root) {
    try {
      return MinorUnits.parse(text(root, "expected_amount"));
    } catch (DomainRuleViolation exception) {
      throw CreationProblem.invalid("expected_amount");
    }
  }

  private static PayerDetails payer(JsonNode payer) {
    requireObject(payer, PAYER_FIELDS, "payer");
    return new PayerDetails(
        text(payer, "document_type"),
        text(payer, "document_number"),
        text(payer, "full_name"),
        text(payer, "email"),
        payer.has("declared_wallet")
            ? Optional.of(text(payer, "declared_wallet"))
            : Optional.empty());
  }

  private static OptionalInt expiration(JsonNode root) {
    if (!root.has("expiration_minutes")) {
      return OptionalInt.empty();
    }
    JsonNode value = root.get("expiration_minutes");
    if (!value.isIntegralNumber() || !value.canConvertToInt()) {
      throw CreationProblem.invalid("expiration_minutes");
    }
    return OptionalInt.of(value.intValue());
  }

  private static Map<String, String> metadata(JsonNode root) {
    if (!root.has("metadata")) {
      return Map.of();
    }
    JsonNode node = root.get("metadata");
    if (!node.isObject() || node.size() > 20) {
      throw CreationProblem.invalid("metadata");
    }
    Map<String, String> result = new HashMap<>();
    Iterator<String> keys = node.fieldNames();
    while (keys.hasNext()) {
      String key = keys.next();
      if (!node.get(key).isTextual()) {
        throw CreationProblem.invalid("metadata");
      }
      result.put(key, node.get(key).textValue());
    }
    return result;
  }

  private static String text(JsonNode object, String field) {
    JsonNode value = object.get(field);
    if (value == null || !value.isTextual()) {
      throw CreationProblem.invalid(field);
    }
    return value.textValue();
  }

  private static void requireObject(JsonNode value, Set<String> fields, String field) {
    if (value == null || !value.isObject()) {
      throw CreationProblem.invalid(field);
    }
    Iterator<String> names = value.fieldNames();
    while (names.hasNext()) {
      if (!fields.contains(names.next())) {
        throw CreationProblem.invalid(field);
      }
    }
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
