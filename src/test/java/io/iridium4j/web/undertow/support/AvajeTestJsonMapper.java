package io.iridium4j.web.undertow.support;

import io.iridium4j.core.result.Result;
import io.iridium4j.serialization.SerializationTarget;
import io.iridium4j.serialization.SerializationType;
import io.iridium4j.serialization.json.JsonMapper;
import io.avaje.jsonb.Jsonb;

public final class AvajeTestJsonMapper implements JsonMapper {

  private final Jsonb jsonb = Jsonb.instance();

  @Override
  public <T> Result<String, Exception> serialize(final SerializationTarget<T> target) {
    return Result.of(() -> jsonb.type(target.type()).toJson(target.value()));
  }

  @Override
  public <T> Result<byte[], Exception> serializeBytes(final SerializationTarget<T> target) {
    return Result.of(() -> jsonb.type(target.type()).toJsonBytes(target.value()));
  }

  @Override
  public <T> Result<SerializationTarget<T>, Exception> deserialize(
      final String content,
      final SerializationType<T> type
  ) {
    return Result.of(() -> type.wrap(jsonb.type(type.type()).fromJson(content)));
  }

  @Override
  public <T> Result<SerializationTarget<T>, Exception> deserializeBytes(
      final byte[] content,
      final SerializationType<T> type
  ) {
    return Result.of(() -> type.wrap(jsonb.type(type.type()).fromJson(content)));
  }
}
