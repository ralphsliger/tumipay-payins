package com.tumipay.api.custodyevent;

import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

@ControllerAdvice(assignableTypes = CustodyEventController.class)
public final class CustodySignatureAdvice extends RequestBodyAdviceAdapter {

  public static final String SIGNED_BODY = "com.tumipay.api.custodyevent.signedBody";
  private static final String SIGNATURE_HEADER = "X-Custody-Signature";

  private final CustodySignatureVerifier verifier;

  public CustodySignatureAdvice(CustodySignatureVerifier verifier) {
    this.verifier = verifier;
  }

  @Override
  public boolean supports(
      MethodParameter parameter,
      Type targetType,
      Class<? extends HttpMessageConverter<?>> converterType) {
    return targetType == CustodyEventRequest.class;
  }

  @Override
  public HttpInputMessage beforeBodyRead(
      HttpInputMessage message,
      MethodParameter parameter,
      Type targetType,
      Class<? extends HttpMessageConverter<?>> converterType)
      throws IOException {
    HttpHeaders headers = message.getHeaders();
    requireIdentityEncoding(headers);
    if (headers.getContentLength() > ReceivedCustodyEvent.MAX_BODY_BYTES) {
      throw new CustodyEventTooLarge();
    }
    byte[] body = boundedBody(message.getBody());
    verify(body, headers);
    return new VerifiedBody(headers, body);
  }

  @Override
  public Object handleEmptyBody(
      Object body,
      HttpInputMessage message,
      MethodParameter parameter,
      Type targetType,
      Class<? extends HttpMessageConverter<?>> converterType) {
    requireIdentityEncoding(message.getHeaders());
    verify(new byte[0], message.getHeaders());
    return body;
  }

  private void verify(byte[] body, HttpHeaders headers) {
    verifier.verify(body, headers.getFirst(SIGNATURE_HEADER));
    RequestContextHolder.currentRequestAttributes()
        .setAttribute(SIGNED_BODY, body, RequestAttributes.SCOPE_REQUEST);
  }

  private static void requireIdentityEncoding(HttpHeaders headers) {
    String encoding = headers.getFirst(HttpHeaders.CONTENT_ENCODING);
    if (encoding != null && !"identity".equalsIgnoreCase(encoding.strip())) {
      throw new UnsupportedContentEncoding();
    }
  }

  private static byte[] boundedBody(InputStream input) throws IOException {
    byte[] body = input.readNBytes(ReceivedCustodyEvent.MAX_BODY_BYTES + 1);
    if (body.length > ReceivedCustodyEvent.MAX_BODY_BYTES) {
      throw new CustodyEventTooLarge();
    }
    return body;
  }

  private record VerifiedBody(HttpHeaders headers, byte[] bytes) implements HttpInputMessage {

    @Override
    public HttpHeaders getHeaders() {
      return headers;
    }

    @Override
    public InputStream getBody() {
      return new ByteArrayInputStream(bytes);
    }
  }
}
