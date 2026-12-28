package io.github.muzachio.moneytrail.notifications.internal;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A push service on this machine: it keeps every request it gets, and answers 201 (taken) unless told
 * otherwise for a device.
 */
final class PushServiceDouble implements AutoCloseable {

    /** What arrived for a device, whose address is {@link #addressOf} its name. */
    @SuppressWarnings("ArrayRecordComponent") // never compared, which is what an array gets wrong
    record Received(String method, String path, Headers headers, byte[] body) {

        String header(String name) {
            return String.valueOf(headers.getFirst(name));
        }
    }

    private static final int TAKEN = 201;

    private final List<Received> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Integer> answers = new ConcurrentHashMap<>();
    private volatile Runnable beforeAnswering = () -> {};
    private final HttpServer server;

    PushServiceDouble() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(new Received(
                    exchange.getRequestMethod(),
                    path,
                    exchange.getRequestHeaders(),
                    exchange.getRequestBody().readAllBytes()));
            beforeAnswering.run();
            // Where a redirect would lead, for the answers that are one.
            exchange.getResponseHeaders().add("Location", "/followed");
            exchange.sendResponseHeaders(answers.getOrDefault(path, TAKEN), -1);
            exchange.close();
        });
        server.start();
    }

    URI addressOf(String device) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + pathOf(device));
    }

    void answer(String device, int status) {
        answers.put(pathOf(device), status);
    }

    /** What a test looks at while the app waits for the answer. */
    void beforeAnswering(Runnable action) {
        beforeAnswering = action;
    }

    List<Received> received() {
        return List.copyOf(requests);
    }

    List<Received> receivedFor(String device) {
        return requests.stream()
                .filter(request -> request.path().equals(pathOf(device)))
                .toList();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static String pathOf(String device) {
        return "/send/" + device;
    }
}
