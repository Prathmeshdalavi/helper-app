package com.helper_backend.modules.chat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.helper_backend.common.exception.ApiException;
import com.helper_backend.common.security.AccountAccess;

import tools.jackson.databind.ObjectMapper;

/**
 * Live delivery at /ws/chat?bookingId=... . The handshake carries the usual Authorization header, so
 * Spring Security authenticates it. A frame is the message text. A message is pushed at once by the
 * server that received it; the others find it in the database within the relay interval.
 */
@Component
public class ChatSocket extends TextWebSocketHandler {

	private final ChatService chat;
	private final AccountAccess access;
	private final ObjectMapper json;
	private final Map<UUID, Set<WebSocketSession>> rooms = new ConcurrentHashMap<>();
	/** Message ids this server has already pushed, with when. */
	private final Map<Long, Long> delivered = new ConcurrentHashMap<>();
	private static final Duration RELAY_WINDOW = Duration.ofSeconds(30);

	public ChatSocket(ChatService chat, AccountAccess access, ObjectMapper json) {
		this.chat = chat;
		this.access = access;
		this.json = json;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws IOException {
		try {
			UUID booking = bookingOf(session);
			chat.requireParticipant(userOf(session), booking);
			WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, 5_000, 64 * 1024);
			session.getAttributes().put("safe", safe);
			if (!rooms.containsKey(booking)) {
				// Earlier messages come from the history endpoint, not from the relay.
				chat.recent(booking, RELAY_WINDOW).forEach(
						m -> delivered.put(((Number) m.get("id")).longValue(), System.currentTimeMillis()));
			}
			rooms.computeIfAbsent(booking, k -> ConcurrentHashMap.newKeySet()).add(safe);
		} catch (RuntimeException e) {
			session.close(CloseStatus.POLICY_VIOLATION);
		}
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
		if (closedIfRevoked(session)) {
			return;
		}
		try {
			publish(bookingOf(session), chat.send(userOf(session), bookingOf(session), message.getPayload()));
		} catch (ApiException e) {
			WebSocketSession safe = (WebSocketSession) session.getAttributes().get("safe");
			safe.sendMessage(new TextMessage(json.writeValueAsString(Map.of("error", e.getMessage()))));
		}
	}

	public void publish(UUID booking, Map<String, Object> message) {
		delivered.put(((Number) message.get("id")).longValue(), System.currentTimeMillis());
		TextMessage frame = new TextMessage(json.writeValueAsString(message));
		for (WebSocketSession session : rooms.getOrDefault(booking, Set.of())) {
			try {
				if (closedIfRevoked(session)) {
					rooms.getOrDefault(booking, Set.of()).remove(session);
					continue;
				}
				session.sendMessage(frame);
			} catch (IOException | IllegalStateException e) {
				rooms.getOrDefault(booking, Set.of()).remove(session);
			}
		}
	}

	/** Pushes messages that arrived through another server to the sockets open on this one. */
	@Scheduled(fixedDelayString = "${platform.chat-relay-interval:2s}", initialDelayString = "5s")
	public void relay() {
		long cutoff = System.currentTimeMillis() - 2 * RELAY_WINDOW.toMillis();
		delivered.values().removeIf(at -> at < cutoff);
		for (UUID booking : rooms.keySet()) {
			for (Map<String, Object> message : chat.recent(booking, RELAY_WINDOW)) {
				if (!delivered.containsKey(((Number) message.get("id")).longValue())) {
					publish(booking, message);
				}
			}
		}
	}

	/** An open socket outlives its handshake, so the account is checked again before each frame. */
	private boolean closedIfRevoked(WebSocketSession session) {
		List<String> roles = session.getPrincipal() instanceof JwtAuthenticationToken token
				? token.getToken().getClaimAsStringList("roles") : List.of();
		if (access.of(userOf(session), roles) == AccountAccess.State.ACTIVE) {
			return false;
		}
		try {
			session.close(CloseStatus.POLICY_VIOLATION);
		} catch (IOException e) {
			// Already gone.
		}
		return true;
	}

	@Override
	public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
		rooms.values().forEach(room -> room.remove(session.getAttributes().get("safe")));
		rooms.values().removeIf(Set::isEmpty);
	}

	private static UUID userOf(WebSocketSession session) {
		return UUID.fromString(session.getPrincipal().getName());
	}

	private static UUID bookingOf(WebSocketSession session) {
		String query = session.getUri().getQuery();
		return UUID.fromString(query == null ? "" : query.replaceFirst("^bookingId=", ""));
	}

	@Configuration
	@EnableWebSocket
	static class Registration implements WebSocketConfigurer {

		private final ChatSocket socket;

		Registration(ChatSocket socket) {
			this.socket = socket;
		}

		@Override
		public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
			// Default origin policy (same origin); native apps send no Origin header.
			registry.addHandler(socket, "/ws/chat");
		}
	}
}
