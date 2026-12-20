package cc.asylum.iridium.web.undertow.config;

import cc.asylum.iridium.config.ConfigurationProperties;
import cc.asylum.iridium.config.Default;

/**
 * Configuration for the embedded Undertow server.
 *
 * @param offloadAll whether every handler is dispatched to a virtual thread;
 *                   when {@code false}, bodyless handlers run inline on the IO thread and
 *                   body-reading handlers are dispatched to virtual threads
 */
@ConfigurationProperties("iridium.server")
public record WebServerConfig(
  @Default("false") boolean offloadAll) {
}
