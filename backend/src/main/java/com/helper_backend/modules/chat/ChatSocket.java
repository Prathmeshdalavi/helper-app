package com.helper_backend.modules.chat;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.annotation.Configuration;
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

import tools.jackson.databind.ObjectMapper;

/**
 * Live delivery at /ws/chat?bookingId=... . The handshake carries the usual Authorization header, so
 * Spring Security authenticates it. A frame is the message text. Delivery is per instance; several
 * instances would need a shared channel, and clients can always re-read the history over REST.
 */
@Component
public class ChatSocket extends TextWebSocketHandler {

	private final ChatService chat;
	private final ObjectMapper json;
	private final Map<UUID, Set<WebSocketSession>> rooms = new ConcurrentHashMap<>();

	public ChatSocket(ChatService chat, ObjectMapper json) {
		this.chat = chat;
		this.json = json;
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws IOException {
		try {
			UUID booking = bookingOf(session);
			chat.requireParticipant(userOf(session), booking);
			WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, 5_000, 64 * 1024);
			session.getAttributes().put("safe", safe);
			rooms.computeIfAbsent(booking, k -> ConcurrentHashMap.newKeySet()).add(safe);
		} catch (RuntimeException e) {
			session.close(CloseStatus.POLICY_VIOLATION);
		}
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
		try {
			publish(bookingOf(session), chat.send(userOf(session), bookingOf(session), message.getPayload()));
		} catch (ApiException e) {
			WebSocketSession safe = (WebSocketSession) session.getAttributes().get("safe");
			safe.sendMessage(new TextMessage(json.writeValueAsString(Map.of("error", e.getMessage()))));
		}
	}

	public void publish(UUID booking, Map<String, Object> message) {
		TextMessage frame = new TextMessage(json.writeValueAsString(message));
		for (WebSocketSession session : rooms.getOrDefault(booking, Set.of())) {
			try {
				session.sendMessage(frame);
			} catch (IOException | IllegalStateException e) {
				rooms.getOrDefault(booking, Set.of()).remove(session);
			}
		}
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
