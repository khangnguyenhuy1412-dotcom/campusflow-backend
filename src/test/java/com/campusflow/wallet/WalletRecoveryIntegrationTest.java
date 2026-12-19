package com.campusflow.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.campusflow.support.IntegrationTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Only the test transaction's own connection to the disposable MySQL instance is closed. */
class WalletRecoveryIntegrationTest extends IntegrationTest {
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;
    @Autowired WalletService wallets;
    @Autowired WalletQueries queries;

    @Test
    void disconnectBeforeCommitDoesNotLeaveAnUnloggedBalance() throws Exception {
        long user=registerVerifiedUser("Disconnect").id();
        var tx=new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var disconnected=new java.util.concurrent.atomic.AtomicBoolean();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            wallets.demo(user);
            var connection=DataSourceUtils.getConnection(dataSource);
            try {
                connection.abort(Runnable::run);
                // Hikari's isClosed() tracks the wrapper. isValid probes the underlying session.
                disconnected.set(!connection.isValid(1));
            } catch (java.sql.SQLException failure) {
                throw new IllegalStateException(failure);
            }
        })).isInstanceOf(RuntimeException.class);
        assertThat(disconnected).isTrue();
        assertThat(queries.member(user,0).events()).isEmpty();
        assertThat(queries.member(user,0).balance().available()).isZero();
        wallets.demo(user);
        var member=queries.member(user,0);
        assertThat(member.events()).hasSize(1);
        assertThat(member.balance().available()).isEqualTo(500000);
    }
}
