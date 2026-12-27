package com.tumipay.api.validation;

import com.tumipay.model.exception.ApplicationProblem;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

public final class DeclaredQueryInterceptor implements HandlerInterceptor {

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    if (handler instanceof HandlerMethod endpoint) {
      requireDeclaredOnce(request.getParameterMap(), declaredParameters(endpoint));
    }
    return true;
  }

  private static Set<String> declaredParameters(HandlerMethod endpoint) {
    return Arrays.stream(endpoint.getMethodParameters())
        .map(parameter -> parameter.getParameterAnnotation(RequestParam.class))
        .filter(Objects::nonNull)
        .map(RequestParam::name)
        .collect(Collectors.toUnmodifiableSet());
  }

  private static void requireDeclaredOnce(Map<String, String[]> received, Set<String> declared) {
    for (Map.Entry<String, String[]> parameter : received.entrySet()) {
      if (!declared.contains(parameter.getKey()) || parameter.getValue().length != 1) {
        throw ApplicationProblem.invalid("query");
      }
    }
  }
}
