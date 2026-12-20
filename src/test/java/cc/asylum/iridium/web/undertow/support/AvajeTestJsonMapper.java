package cc.asylum.iridium.web.undertow.support;

import cc.asylum.iridium.core.result.Result;
import cc.asylum.iridium.serialization.SerializationTarget;
import cc.asylum.iridium.serialization.SerializationType;
import cc.asylum.iridium.serialization.json.JsonMapper;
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
