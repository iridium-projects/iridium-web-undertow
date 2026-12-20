package cc.asylum.iridium.web.undertow;

import cc.asylum.iridium.core.bean.Bean;
import cc.asylum.iridium.core.component.Component;
import cc.asylum.iridium.web.undertow.config.WebServerConfig;

/**
 * Registers the Undertow web server as a bean with constructor-injected server
 * configuration.
 */
@Component
public final class UndertowWebServerFactory {

  /**
   * Creates the Undertow web server.
   *
   * @param config the bound Undertow server configuration
   * @return the configured web server
   */
  @Bean
  public UndertowWebServer webServer(final WebServerConfig config) {
    return new UndertowWebServer(config);
  }
}
