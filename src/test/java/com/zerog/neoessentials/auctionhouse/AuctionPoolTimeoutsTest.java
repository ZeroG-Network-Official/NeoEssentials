package com.zerog.neoessentials.auctionhouse;

import com.zerog.neoessentials.bank.PoolTimeoutsTest;
import org.junit.jupiter.api.Test;

/** #183: the same short waits as the bank's pool, see {@link PoolTimeoutsTest}. */
class AuctionPoolTimeoutsTest {
    @Test
    void theAuctionPoolChecksConnectionsWithinASecond() {
        PoolTimeoutsTest.assertShortWaits(MySqlLotStore.poolConfig("jdbc:mysql://127.0.0.1:3306/ah", "u", "p"));
    }
}
