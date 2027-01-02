package com.zerog.neoessentials.bank;

import com.zaxxer.hikari.HikariConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #183: the bank's pool checks an idle connection's health within 1 second, so a database that
 * hangs holds a payment on the server thread about as long as the connection wait (3 seconds),
 * not Hikari's 5 second default for that check.
 */
public class PoolTimeoutsTest {
    /** Also used by the auction house's test. */
    public static void assertShortWaits(HikariConfig config) {
        config.validate(); // Hikari's own checks: it would quietly change a value it does not accept
        assertEquals(3000, config.getConnectionTimeout());
        assertEquals(1000, config.getValidationTimeout());
        assertTrue(config.getValidationTimeout() < config.getConnectionTimeout());
    }

    @Test
    void theBankPoolChecksConnectionsWithinASecond() {
        assertShortWaits(MySqlLedger.poolConfig("jdbc:mysql://127.0.0.1:3306/bank", "u", "p"));
    }
}
