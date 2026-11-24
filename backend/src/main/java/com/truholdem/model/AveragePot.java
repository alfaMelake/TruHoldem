package com.truholdem.model;

import java.util.UUID;

/** A table's average pot, worked out by the database from the hands saved there. */
public record AveragePot(UUID gameId, double averagePot) {
}
