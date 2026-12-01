package com.bpl.orderapp.admin.log;

import com.bpl.orderapp.admin.websocket.WebSocketBroadcast;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The stored log lines of each application: which lines of a script's output are new, and adding them.
 *
 * <p>Each application keeps only its newest 500 lines. Line numbers keep rising and are never reused,
 * so the browser can tell lines apart. This class is not transactional.
 */
@Component
public class LogLineStore {

    private static final int MAX_RETAINED_LINES = 500;

    /** Starts the lines the poller itself adds when it cannot read the log. */
    static final String FAILURE_PREFIX = "[ERROR] Log poll failed: ";

    private final ApplicationLogLineRepository repository;
    private final WebSocketBroadcast broadcast;

    public LogLineStore(ApplicationLogLineRepository repository, WebSocketBroadcast broadcast) {
        this.repository = repository;
        this.broadcast = broadcast;
    }

    /**
     * The log script prints the end of the remote log every time, so most of its output has usually
     * been stored already.
     *
     * @return the lines of {@code rawOutput} not stored yet, oldest first; blank lines at the end of
     *     the output are ignored
     */
    public List<String> linesNotYetStored(Long applicationId, String rawOutput) {
        String[] batch = rawOutput.split("\n");
        int end = batch.length;
        while (end > 0 && batch[end - 1].isBlank()) end--;

        // The poller's own error lines are not part of the remote log, so they are left out of the comparison.
        List<String> stored = repository.findByApplicationIdOrderByLineNumberAsc(applicationId).stream()
                .map(ApplicationLogLine::getContent)
                .filter(content -> !content.startsWith(FAILURE_PREFIX))
                .toList();
        return LogDedup.newLines(Arrays.asList(Arrays.copyOf(batch, end)), stored);
    }

    /** Stores one line, removes lines beyond the limit, then sends the new line to viewers. */
    public void append(Long applicationId, String content) {
        long nextLineNumber = repository
                .findFirstByApplicationIdOrderByLineNumberDesc(applicationId)
                .map(last -> last.getLineNumber() + 1)
                .orElse(1L);
        Instant now = Instant.now();
        repository.save(new ApplicationLogLine(applicationId, nextLineNumber, content, now));
        repository.deleteUpToLine(applicationId, nextLineNumber - MAX_RETAINED_LINES);
        broadcast.broadcast(applicationId, content, nextLineNumber, now.toString());
    }
}
