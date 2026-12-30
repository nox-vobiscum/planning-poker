package com.example.planningpoker.persistence;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Used while permanent rooms are switched off. */
@Component
@ConditionalOnProperty(name = "features.persistentRooms.enabled", havingValue = "false", matchIfMissing = true)
public class NoOpPersistentRooms implements PersistentRooms {

    @Override
    public boolean exists(String code) {
        return false;
    }
}
