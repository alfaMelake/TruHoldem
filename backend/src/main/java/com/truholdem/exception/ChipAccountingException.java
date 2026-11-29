package com.truholdem.exception;

import java.util.List;
import java.util.UUID;

/**
 * The chips at a table did not add up after an operation: something would have created or
 * destroyed chips. The operation is refused -- its transaction rolls back, leaving the table as
 * it was before it -- and an accounting alert has been raised.
 *
 * <p>Deliberately not an {@link IllegalStateException}: that is how an ordinary refusal ("not
 * your turn") is signalled, and code that recovers from a refusal must never swallow this.
 */
public class ChipAccountingException extends RuntimeException {

    private final UUID tableId;
    private final String operation;
    private final List<String> problems;

    public ChipAccountingException(UUID tableId, String operation, List<String> problems) {
        super("Chip accounting failed at table " + tableId + " during " + operation + ": " + String.join("; ", problems));
        this.tableId = tableId;
        this.operation = operation;
        this.problems = List.copyOf(problems);
    }

    public UUID getTableId() {
        return tableId;
    }

    public String getOperation() {
        return operation;
    }

    public List<String> getProblems() {
        return problems;
    }
}
