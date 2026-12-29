package com.example.planningpoker.service;

import com.example.planningpoker.model.Participant;
import com.example.planningpoker.model.Room;
import com.example.planningpoker.persistence.PersistenceHook;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Quick rooms disappear 48 hours after the last connection (promise of the privacy page). */
class GameServiceQuickRoomCleanupTest {

    private static final long RETENTION = TimeUnit.HOURS.toMillis(48);

    private static Room roomWithGuest(GameService service, String code) {
        Room room = service.getOrCreateRoom(code);
        Participant guest = new Participant("Guest");
        guest.setVote("5");
        room.addParticipant(guest);
        return room;
    }

    @Test
    void abandonedRoomIsRemovedAfter48HoursButNotBefore() {
        var service = new GameService();
        var room = roomWithGuest(service, "sweep-1");
        service.rememberClientName("sweep-1", "cid", "Guest");
        long last = room.getLastActivityAt();

        service.sweepQuickRooms(last + RETENTION - 1);
        assertSame(room, service.getRoom("sweep-1"));

        service.sweepQuickRooms(last + RETENTION);
        assertNull(service.getRoom("sweep-1"));
        assertNull(service.getClientName("sweep-1", "cid"), "names are removed together with the room");
        assertNotSame(room, service.getOrCreateRoom("sweep-1"), "the code starts a fresh room");
    }

    @Test
    void openConnectionKeepsTheRoomAndRestartsThePeriod() {
        var service = new GameService();
        var room = roomWithGuest(service, "sweep-2");
        var session = mock(WebSocketSession.class);
        when(session.isOpen()).thenReturn(true);
        service.addSession(session, room);
        long later = room.getLastActivityAt() + 10 * RETENTION;

        service.sweepQuickRooms(later);
        assertSame(room, service.getRoom("sweep-2"));

        when(session.isOpen()).thenReturn(false);
        service.sweepQuickRooms(later + RETENTION - 1);
        assertSame(room, service.getRoom("sweep-2"));
        service.sweepQuickRooms(later + RETENTION);
        assertNull(service.getRoom("sweep-2"));
    }

    @Test
    void persistentRoomsKeepTheirOwnLifeCycle() {
        var hook = mock(PersistenceHook.class);
        when(hook.roomState(any())).thenReturn(Map.of("persistent", true));
        var service = GameService.withHook(() -> hook);
        var room = roomWithGuest(service, "sweep-3");

        service.sweepQuickRooms(room.getLastActivityAt() + 10 * RETENTION);

        assertSame(room, service.getRoom("sweep-3"));
        verify(hook, never()).onClosed(any());
    }
}
