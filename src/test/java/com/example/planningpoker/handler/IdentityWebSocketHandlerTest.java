package com.example.planningpoker.handler;

import com.example.planningpoker.service.GameService;
import com.example.planningpoker.controller.SignalController;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.*;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class IdentityWebSocketHandlerTest {
    private final AtomicLong now = new AtomicLong();
    private final List<Runnable> scheduled = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler = testScheduler();
    private final GameService service = new GameService(now::get, scheduler);
    private ScheduledExecutorService testScheduler() {
        ScheduledExecutorService timer = mock(ScheduledExecutorService.class);
        when(timer.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(call -> {
            scheduled.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        return timer;
    }
    private final GameWebSocketHandler commands = new GameWebSocketHandler(service);
    private final IdentityWebSocketHandler gateway = new IdentityWebSocketHandler(service, commands, now::get, false);
    private final JsonMapper json = new JsonMapper();
    private final AtomicInteger ids = new AtomicInteger();
    @AfterEach void stop() { gateway.shutdown(); }

    private final class Client {
        final WebSocketSession socket = mock(WebSocketSession.class);
        final List<String> frames = new CopyOnWriteArrayList<>();
        final Set<String> droppedTypes = ConcurrentHashMap.newKeySet();
        final AtomicBoolean open = new AtomicBoolean(true);
        Client(String query) throws Exception {
            when(socket.getId()).thenReturn("socket-" + ids.incrementAndGet());
            when(socket.getUri()).thenReturn(URI.create("ws://localhost/gameSocket" + query));
            when(socket.isOpen()).thenAnswer(i -> open.get());
            doAnswer(i -> {
                String payload = ((TextMessage) i.getArgument(0)).getPayload();
                try {
                    Object type = json.readValue(payload, Map.class).get("type");
                    if (droppedTypes.contains(type)) return null;
                } catch (Exception ignored) {}
                frames.add(payload);
                return null;
            })
                    .when(socket).sendMessage(any());
            doAnswer(i -> { open.set(false); gateway.afterConnectionClosed(socket, i.getArgument(0)); return null; })
                    .when(socket).close(any(CloseStatus.class));
            gateway.afterConnectionEstablished(socket);
        }
        void send(String text) { gateway.handleTextMessage(socket, new TextMessage(text)); }
        void send(Map<String, ?> value) { send(json.writeValueAsString(value)); }
        Map<String, Object> last(String type) {
            for (int i = frames.size() - 1; i >= 0; i--) {
                try {
                    Map<String, Object> value = json.readValue(frames.get(i), Map.class);
                    if (type.equals(value.get("type"))) return value;
                } catch (Exception ignored) {}
            }
            return Map.of();
        }
        long count(String type) {
            return frames.stream().filter(frame -> {
                try { return type.equals(json.readValue(frame, Map.class).get("type")); }
                catch (Exception ignored) { return false; }
            }).count();
        }
        void disconnect() { open.set(false); gateway.afterConnectionClosed(socket, CloseStatus.NORMAL); }
    }

    private Client client() throws Exception { return new Client(""); }
    private Map<String, Object> begin(Client c, String name) {
        c.send(Map.of("version", 2, "type", "newJoin", "roomCode", " rq-qmx ", "participantName", name));
        Map<String, Object> grant = c.last("identityGrant");
        assertFalse(grant.isEmpty());
        return grant;
    }
    private Map<String, Object> join(Client c, String name) {
        Map<String, Object> grant = begin(c, name);
        c.send("identityAck");
        assertEquals(name, c.last("identityReady").get("yourName"));
        return grant;
    }
    private void resume(Client c, Map<String, Object> grant) {
        Map<String, Object> request = new HashMap<>(grant);
        request.put("type", "resume"); request.put("version", 2); request.put("roomCode", " rq-qmx ");
        c.send(request);
    }
    private void advance(int seconds) { now.addAndGet(Duration.ofSeconds(seconds).toNanos()); }
    private void heartbeat(Client c) { c.send("identityPong:" + c.last("identityChallenge").get("nonce")); }

    @Test void legacyAndUnauthenticatedCommandsNeverJoinOrReceiveRoomState() throws Exception {
        Client legacy = new Client("?roomCode=RQQMX&participantName=Host&cid=known");
        assertFalse(legacy.open.get());
        assertTrue(legacy.frames.isEmpty());
        Client raw = client(); raw.send("revealCards");
        assertFalse(raw.open.get());
        assertNull(service.getRoom("RQQMX"));
        assertEquals(410, new SignalController(service).bye("RQQMX", "known").getStatusCode().value());
    }

    @Test void initialGrantRequiresAcknowledgementAndAbandonedReservationExpires() throws Exception {
        Client pending = client(); Map<String, Object> lost = begin(pending, "Host");
        assertFalse(service.nameAvailability("RQQMX", "Host").available());
        assertNull(service.getRoom("RQQMX").getParticipant("Host"));
        assertTrue(pending.last("roomState").isEmpty());
        Client collision = client();
        collision.send(Map.of("version", 2, "type", "newJoin", "roomCode", " rq-qmx ", "participantName", "Host"));
        assertEquals("nameTaken", collision.last("identityError").get("reason"));
        advance(30); gateway.sweep();
        assertFalse(pending.open.get());
        assertTrue(service.nameAvailability("RQQMX", "Host").available());
        Client fresh = client(); join(fresh, "Host");
        Client stale = client(); resume(stale, lost);
        assertEquals("invalid", stale.last("identityError").get("reason"));
    }

    @Test void advisoryAvailabilityDoesNotPermitTwoConcurrentNewJoins() throws Exception {
        Client a = client(), b = client();
        assertTrue(service.nameAvailability("RQQMX", "Same").available());
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> attempts = new ArrayList<>();
            for (Client c : List.of(a, b)) {
                attempts.add(pool.submit(() -> {
                    try { start.await(); } catch (InterruptedException e) { throw new RuntimeException(e); }
                    c.send(Map.of("version", 2, "type", "newJoin", "roomCode", " rq-qmx ", "participantName", "Same"));
                }));
            }
            start.countDown();
            for (Future<?> attempt : attempts) attempt.get(5, TimeUnit.SECONDS);
            Client winner = a.last("identityGrant").isEmpty() ? b : a;
            Client loser = winner == a ? b : a;
            assertEquals("nameTaken", loser.last("identityError").get("reason"));
            assertTrue(loser.last("identityGrant").isEmpty());
            winner.send("identityAck");
            assertEquals(1, service.getRoom("RQQMX").getParticipants().size());
            assertEquals("Same", winner.last("identityReady").get("yourName"));
            assertFalse(service.nameAvailability("RQQMX", "Same").available());
        } finally { pool.shutdownNow(); }
    }

    @Test void pendingDisconnectReleasesOnlyItsOwnRoomReservation() throws Exception {
        Client pending = client(); begin(pending, "Same");
        var other = service.getOrCreateRoom("THERE");
        assertTrue(other.reserveName("Same", "other-socket"));
        pending.disconnect();
        assertTrue(service.nameAvailability("RQQMX", "Same").available());
        assertFalse(service.nameAvailability("THERE", "Same").available());
    }
    @Test void handshakeDeadlineIsEnforcedWithoutADisconnectEvent() throws Exception {
        Client c = client(); advance(10); gateway.sweep();
        assertFalse(c.open.get());
        assertNull(service.getRoom("RQQMX"));
    }

    @Test void slowRoomStoreDoesNotCountAgainstTheClient() throws Exception {
        var hook = mock(com.example.planningpoker.persistence.PersistenceHook.class);
        var allowed = new com.example.planningpoker.persistence.PersistenceHook.JoinDecision(true, "RQQMX", null);
        when(hook.gateNewJoin(any(), any())).thenAnswer(i -> { advance(25); gateway.sweep(); return allowed; });
        when(hook.recheckNewJoin(any(), any())).thenReturn(allowed);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<com.example.planningpoker.persistence.PersistenceHook> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(hook);
        gateway.setPersistence(provider);
        Client c = client();
        join(c, "Host");
        assertTrue(c.open.get());
        assertEquals("Host", c.last("identityReady").get("yourName"));
    }

    @Test void resumePreservesVoteSpectatorAndRenamedIdentity() throws Exception {
        Client first = client(); Map<String, Object> grant = join(first, "Host");
        first.send("vote:ignored:5");
        first.send("participation:false");
        first.send("rename:Renamed");
        String vote = service.getRoom("RQQMX").getParticipant("Renamed").getVote();
        first.disconnect();
        Client second = client(); resume(second, grant);
        assertEquals("Renamed", second.last("identityReady").get("yourName"));
        var p = service.getRoom("RQQMX").getParticipant("Renamed");
        assertTrue(p.isSpectator());
        assertEquals(vote, p.getVote());
        assertEquals(1, service.getRoom("RQQMX").getParticipants().size());
        first.send("participation:true");
        gateway.afterConnectionClosed(first.socket, CloseStatus.NORMAL);
        assertTrue(p.isSpectator());
        assertTrue(p.isActive());
    }

    @Test void activeOwnerRejectsParallelTabWithoutDisclosingState() throws Exception {
        Client owner = client(); Map<String, Object> grant = join(owner, "Host");
        Client second = client(); resume(second, grant);
        assertEquals("activeElsewhere", second.last("identityError").get("reason"));
        assertTrue(second.last("identityReady").isEmpty());
        second.send("vote:Host:40");
        assertNull(service.getRoom("RQQMX").getParticipant("Host").getVote());
        owner.send("vote:Host:3");
        assertEquals("3", service.getRoom("RQQMX").getParticipant("Host").getVote());
    }

    @Test void authenticatedNavigationReleasePreservesStateAndFencesLateDisconnect() throws Exception {
        Client old = client(); Map<String, Object> grant = join(old, "Host");
        old.send("vote:Host:8");
        Client spectator = client(); Map<String, Object> spectatorGrant = join(spectator, "Spectator");
        spectator.send("participation:false");
        spectator.send("releaseForNavigation");
        Client resumedSpectator = client(); resume(resumedSpectator, spectatorGrant);

        old.send("releaseForNavigation");
        assertFalse(old.last("navigationReleased").isEmpty());
        assertFalse(old.open.get());
        var participant = service.getRoom("RQQMX").getParticipant("Host");
        assertEquals("8", participant.getVote());
        assertTrue(participant.isHost());
        assertTrue(service.getRoom("RQQMX").getParticipant("Spectator").isSpectator());

        Client resumed = client(); resume(resumed, grant);
        assertFalse(resumed.last("identityReady").isEmpty());
        gateway.afterConnectionClosed(old.socket, CloseStatus.NORMAL);
        List.copyOf(scheduled).forEach(Runnable::run);
        assertTrue(participant.isActive());
        assertTrue(participant.isHost());
        resumed.send("vote:Host:5");
        assertEquals("5", participant.getVote());
        assertTrue(service.getRoom("RQQMX").getParticipant("Spectator").isActive());
    }

    @Test void unauthenticatedOrStaleSocketCannotReleaseCurrentNavigationOwner() throws Exception {
        Client pending = client(); begin(pending, "Pending");
        pending.send("releaseForNavigation");
        assertEquals("ackRequired", pending.last("identityError").get("reason"));

        Client old = client(); Map<String, Object> grant = join(old, "Host");
        old.send("releaseForNavigation");
        Client current = client(); resume(current, grant);
        old.send("releaseForNavigation");

        Client parallel = client(); resume(parallel, grant);
        assertEquals("activeElsewhere", parallel.last("identityError").get("reason"));
        current.send("vote:Host:3");
        assertEquals("3", service.getRoom("RQQMX").getParticipant("Host").getVote());
    }

    @Test void lostNavigationReleaseAcknowledgementDoesNotRetainOwnership() throws Exception {
        Client old = client(); Map<String, Object> grant = join(old, "Host");
        old.droppedTypes.add("navigationReleased");
        old.send("releaseForNavigation");
        assertTrue(old.last("navigationReleased").isEmpty());

        Client resumed = client(); resume(resumed, grant);
        assertFalse(resumed.last("identityReady").isEmpty());
        resumed.send("vote:Host:8");
        assertEquals("8", service.getRoom("RQQMX").getParticipant("Host").getVote());
    }

    @Test void staleSocketIsFencedAndLatePongOrCloseCannotDamageNewOwner() throws Exception {
        Client old = client(); Map<String, Object> grant = join(old, "Host");
        advance(45); // socket still reports open; no transport close event.
        Client resumed = client(); resume(resumed, grant);
        assertFalse(resumed.last("identityReady").isEmpty());
        assertFalse(old.open.get());
        old.send("vote:Host:40"); heartbeat(old);
        gateway.afterConnectionClosed(old.socket, CloseStatus.NORMAL);
        resumed.send("vote:Host:5");
        assertEquals("5", service.getRoom("RQQMX").getParticipant("Host").getVote());
        assertTrue(service.getRoom("RQQMX").getParticipant("Host").isActive());
    }

    @Test void onlyMatchingChallengeResponseRenewsLease() throws Exception {
        Client c = client(); Map<String, Object> grant = join(c, "Host");
        advance(30); heartbeat(c);
        advance(15); gateway.sweep();
        assertTrue(c.open.get());
        c.send("identityPong:wrong");
        c.send("ping"); // Legacy client pings do not renew the identity lease.
        advance(30); gateway.sweep();
        assertFalse(c.open.get());
        Client resumed = client(); resume(resumed, grant);
        assertFalse(resumed.last("identityReady").isEmpty());
    }

    @Test void concurrentRejoinsProduceOneOwner() throws Exception {
        Client old = client(); Map<String, Object> grant = join(old, "Host"); old.disconnect();
        Client a = client(); Client b = client();
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var fa = pool.submit(() -> { assertTrue(start.await(5, TimeUnit.SECONDS)); resume(a, grant); return true; });
            var fb = pool.submit(() -> { assertTrue(start.await(5, TimeUnit.SECONDS)); resume(b, grant); return true; });
            start.countDown(); fa.get(5, TimeUnit.SECONDS); fb.get(5, TimeUnit.SECONDS);
        }
        assertEquals(1, (a.last("identityReady").isEmpty() ? 0 : 1) + (b.last("identityReady").isEmpty() ? 0 : 1));
        assertEquals(1, service.getRoom("RQQMX").getParticipants().size());
    }

    @Test void exitReleasesNameButNeverRestoresOldProofOrState() throws Exception {
        Client old = client(); Map<String, Object> grant = join(old, "Host");
        Client observer = client(); join(observer, "Observer");
        old.send("vote:Host:8"); old.send("participation:false"); old.send("intentionalLeave");
        assertFalse(old.last("exited").isEmpty());
        assertEquals(1, observer.count("participantLeft"));
        assertNull(service.getRoom("RQQMX").getParticipant("Host"));
        assertNull(service.getClientName("RQQMX", (String) grant.get("participantId")));
        Client fresh = client(); Map<String, Object> replacement = join(fresh, "Host");
        assertNotEquals(grant.get("participantId"), replacement.get("participantId"));
        assertNull(service.getRoom("RQQMX").getParticipant("Host").getVote());
        assertFalse(service.getRoom("RQQMX").getParticipant("Host").isSpectator());
        old.send("vote:Host:40");
        Client stale = client(); resume(stale, grant);
        assertEquals("invalid", stale.last("identityError").get("reason"));
        assertNull(service.getRoom("RQQMX").getParticipant("Host").getVote());
    }

    @Test void kickRevokesProofAndGuestsCannotRunHostCommands() throws Exception {
        Client host = client(); join(host, "Host");
        Client guest = client(); Map<String, Object> proof = join(guest, "Guest");
        guest.send("revealCards"); guest.send("resetRoom"); guest.send("kick:Host");
        assertFalse(service.getRoom("RQQMX").areVotesRevealed());
        assertNotNull(service.getRoom("RQQMX").getParticipant("Host"));
        host.send("kick:Guest");
        assertNull(service.getRoom("RQQMX").getParticipant("Guest"));
        guest.send("vote:Guest:40");
        Client rejected = client(); resume(rejected, proof);
        assertEquals("invalid", rejected.last("identityError").get("reason"));
        Client fresh = client(); join(fresh, "Guest");
        assertNull(service.getRoom("RQQMX").getParticipant("Guest").getVote());
    }

    @Test void onlyTheHostCanStartARoundAndClearTheTopic() throws Exception {
        Client host = client(); join(host, "Host");
        Client guest = client(); join(guest, "Guest");
        host.send("topicSave:PROJ-1"); host.send("vote:Host:5"); host.send("revealCards");
        guest.send("resetRoomClearTopic"); guest.send("resetRoom");
        assertTrue(service.getRoom("RQQMX").areVotesRevealed());
        assertEquals("PROJ-1", service.getRoom("RQQMX").getTopicLabel());
        host.send("resetRoomClearTopic");
        assertFalse(service.getRoom("RQQMX").areVotesRevealed());
        assertNull(service.getRoom("RQQMX").getTopicLabel());
    }

    @Test void transferredHostRightsAreNotReclaimedOnResume() throws Exception {
        Client oldHost = client(); Map<String, Object> proof = join(oldHost, "Host");
        Client next = client(); join(next, "Next");
        oldHost.send("makeHost:Next"); oldHost.disconnect();
        Client resumed = client(); resume(resumed, proof);
        resumed.send("revealCards");
        assertEquals("Next", service.getRoom("RQQMX").getHost().getName());
        assertFalse(service.getRoom("RQQMX").areVotesRevealed());
    }

    @Test void closeAndRecreatedRoomRejectPriorInstanceCredentials() throws Exception {
        Client host = client(); Map<String, Object> proof = join(host, "Host");
        host.send("closeRoom"); assertNull(service.getRoom("RQQMX"));
        Client fresh = client(); Map<String, Object> newProof = join(fresh, "Host");
        assertNotEquals(proof.get("roomInstanceId"), newProof.get("roomInstanceId"));
        Client stale = client(); resume(stale, proof);
        assertEquals("invalid", stale.last("identityError").get("reason"));
        host.send("closeRoom");
        assertNotNull(service.getRoom("RQQMX"));
    }
    @Test void oldPresenceTimersCannotDeactivateRejoinedOrReplacedParticipation() throws Exception {
        Client host = client(); Map<String, Object> proof = join(host, "Host");
        Client guest = client(); join(guest, "Guest");
        host.disconnect();
        List<Runnable> oldTimers = List.copyOf(scheduled); scheduled.clear();
        Client resumed = client(); resume(resumed, proof);
        oldTimers.forEach(Runnable::run);
        assertTrue(service.getRoom("RQQMX").getParticipant("Host").isActive());
        assertEquals("Host", service.getRoom("RQQMX").getHost().getName());
        resumed.send("intentionalLeave");
        Client newPerson = client(); join(newPerson, "Host");
        oldTimers.forEach(Runnable::run);
        assertTrue(service.getRoom("RQQMX").getParticipant("Host").isActive());
    }

    @Test void actualDisconnectTransfersHostAndResumeDoesNotUndoIt() throws Exception {
        Client host = client(); Map<String, Object> proof = join(host, "Host");
        Client guest = client(); join(guest, "Guest");
        host.disconnect();
        List.copyOf(scheduled).forEach(Runnable::run);
        assertEquals("Guest", service.getRoom("RQQMX").getHost().getName());
        Client resumed = client(); resume(resumed, proof);
        resumed.send("revealCards");
        assertEquals("Guest", service.getRoom("RQQMX").getHost().getName());
        assertFalse(service.getRoom("RQQMX").areVotesRevealed());
    }

    @Test void gameAndSnapshotWritesLeaveTheRoomMonitorBeforeSocketIo() throws Exception {
        Client host = client(); join(host, "Host");
        var room = service.getRoom("RQQMX");
        doAnswer(call -> {
            assertFalse(Thread.holdsLock(room), "Network write while holding Room monitor");
            return null;
        }).when(host.socket).sendMessage(any());
        host.send("vote:Host:5");
        host.send("requestSync");
        host.send("intentionalLeave");
    }

    @Test void roomKeyCleanupCannotInvalidateAnotherRoom() throws Exception {
        Client a = client(); Map<String, Object> proof = join(a, "Host");
        Client b = client();
        b.send(Map.of("version", 2, "type", "newJoin", "roomCode", "THERE", "participantName", "Host"));
        Map<String, Object> other = b.last("identityGrant"); b.send("identityAck");
        a.send("closeRoom");
        assertEquals("Host", service.getClientName("THERE", (String) other.get("participantId")));
        b.send("vote:Host:8");
        assertEquals("8", service.getRoom("THERE").getParticipant("Host").getVote());
    }
}
