package cc.asylum.iridium.web.undertow;

import cc.asylum.iridium.web.router.Request;
import io.undertow.util.HeaderMap;
import io.undertow.util.HeaderValues;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

record UndertowHeaders(HeaderMap source) implements Request.HeaderSource {

  @Override
  public String first(final String name) {
    return source.getFirst(name);
  }

  @Override
  public List<String> values(final String name) {
    final HeaderValues values = source.get(name);
    if (values == null) {
      return List.of();
    }

    if (values.size() == 1) {
      return List.of(values.getFirst());
    }

    return List.copyOf(values);
  }

  @Override
  public Map<String, List<String>> snapshot() {
    final Map<String, List<String>> headers = new LinkedHashMap<>();

    for (final var values : source) {
      headers.put(values.getHeaderName().toString(), List.copyOf(values));
    }

    return headers;
  }
}
