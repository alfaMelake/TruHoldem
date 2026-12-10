package com.truholdem.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The room's starting cash tables ({@code app.lobby.*}).
 *
 * <p>Each entry is made at start-up if no table has its key yet, and never touched again: the
 * tables are run from the administration dashboard from then on, which can rename them, change
 * their stakes and buy-in range, close them to new players or take them out of service, and make
 * more. Matching by key means restarting never makes a second copy.
 */
@Component
@ConfigurationProperties(prefix = "app.lobby")
public class LobbyProperties {

    /** Whether start-up makes and updates the tables below. Off for tests that want an empty room. */
    private boolean seed = true;

    private List<Table> tables = new ArrayList<>();

    public boolean isSeed() {
        return seed;
    }

    public void setSeed(boolean seed) {
        this.seed = seed;
    }

    public List<Table> getTables() {
        return tables;
    }

    public void setTables(List<Table> tables) {
        this.tables = tables;
    }

    /** One lobby table. */
    public static class Table {

        /** Stable and unique: how the table is found again on the next start-up. Never shown. */
        private String key;

        /** What players see it called. */
        private String name;

        private int smallBlind;

        private int bigBlind;

        private int maxSeats = 6;

        public Table() {
        }

        public Table(String key, String name, int smallBlind, int bigBlind, int maxSeats) {
            this.key = key;
            this.name = name;
            this.smallBlind = smallBlind;
            this.bigBlind = bigBlind;
            this.maxSeats = maxSeats;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getSmallBlind() {
            return smallBlind;
        }

        public void setSmallBlind(int smallBlind) {
            this.smallBlind = smallBlind;
        }

        public int getBigBlind() {
            return bigBlind;
        }

        public void setBigBlind(int bigBlind) {
            this.bigBlind = bigBlind;
        }

        public int getMaxSeats() {
            return maxSeats;
        }

        public void setMaxSeats(int maxSeats) {
            this.maxSeats = maxSeats;
        }
    }
}
