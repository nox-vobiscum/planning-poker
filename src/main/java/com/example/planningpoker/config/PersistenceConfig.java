package com.example.planningpoker.config;

import com.example.planningpoker.persistence.FileRoomStore;
import com.example.planningpoker.persistence.InMemoryRoomStore;
import com.example.planningpoker.persistence.RoomStore;
import com.example.planningpoker.storage.FileStorage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** Wiring of persistent rooms: properties, clock and the room store selected by {@code app.storage.mode}. */
@Configuration
@EnableConfigurationProperties({PersistenceProperties.class, PasswordProperties.class})
public class PersistenceConfig {

  @Bean
  @ConditionalOnMissingBean
  public Clock clock() {
    return Clock.systemUTC();
  }

  /** mode=ftps: one JSON file per room on the FTPS space. */
  @Bean
  @ConditionalOnProperty(name = "app.storage.mode", havingValue = "ftps")
  public RoomStore ftpsRoomStore(FileStorage fileStorage) {
    return new FileRoomStore(fileStorage);
  }

  /** mode=memory: volatile store for tests and the e2e profile. */
  @Bean
  @ConditionalOnProperty(name = "app.storage.mode", havingValue = "memory")
  public RoomStore inMemoryRoomStore() {
    return new InMemoryRoomStore();
  }
}
