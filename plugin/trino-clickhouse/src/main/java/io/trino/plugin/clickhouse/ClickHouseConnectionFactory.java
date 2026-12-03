/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.trino.plugin.clickhouse;

import io.trino.plugin.jdbc.ConnectionFactory;
import io.trino.plugin.jdbc.ForwardingConnection;
import io.trino.plugin.jdbc.credential.CredentialProvider;
import io.trino.spi.connector.ConnectorSession;
import jakarta.annotation.PreDestroy;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Properties;

import static java.util.Objects.requireNonNull;

public class ClickHouseConnectionFactory
        implements ConnectionFactory
{
    private final Driver driver;
    private final String connectionUrl;
    private final Properties connectionProperties;
    private final CredentialProvider credentialProvider;
    private final ConnectionFactory delegate;

    public ClickHouseConnectionFactory(
            Driver driver,
            String connectionUrl,
            Properties connectionProperties,
            CredentialProvider credentialProvider,
            ConnectionFactory delegate)
    {
        this.driver = requireNonNull(driver, "driver is null");
        this.connectionUrl = requireNonNull(connectionUrl, "connectionUrl is null");
        this.connectionProperties = new Properties();
        this.connectionProperties.putAll(requireNonNull(connectionProperties, "connectionProperties is null"));
        this.credentialProvider = requireNonNull(credentialProvider, "credentialProvider is null");
        this.delegate = requireNonNull(delegate, "delegate is null");
    }

    @Override
    public Connection openConnection(ConnectorSession session)
            throws SQLException
    {
        Optional<String> sessionId = ClickHouseWriteSession.current();
        if (sessionId.isEmpty()) {
            return disableTransactions(delegate.openConnection(session));
        }
        Properties properties = new Properties();
        properties.putAll(connectionProperties);
        credentialProvider.getConnectionUser(Optional.of(session.getIdentity()))
                .ifPresent(user -> properties.setProperty("user", user));
        credentialProvider.getConnectionPassword(Optional.of(session.getIdentity()))
                .ifPresent(password -> properties.setProperty("password", password));
        // One ClickHouse session for every write connection of this query. The driver retries
        // ERROR_SESSION_IS_LOCKED until session_timeout, because a session runs one statement at a time.
        properties.setProperty("session_id", sessionId.get());
        properties.setProperty("session_timeout", ClickHouseWriteSession.SESSION_TIMEOUT_SECONDS);
        properties.setProperty("repeat_on_session_lock", "true");
        Connection connection = driver.connect(connectionUrl, properties);
        if (connection == null) {
            throw new SQLException("Driver does not accept " + connectionUrl);
        }
        return disableTransactions(connection);
    }

    private static Connection disableTransactions(Connection connection)
    {
        return new ForwardingConnection()
        {
            @Override
            protected Connection delegate()
            {
                return connection;
            }

            // Since https://github.com/ClickHouse/clickhouse-jdbc/commit/259682eaa8d5af741e4df57ca745f21ae3ae574c setAutoCommit(false) will fail
            @Override
            public void setAutoCommit(boolean autoCommit) {}

            @Override
            public void commit() {}

            @Override
            public void rollback() {}
        };
    }

    @Override
    @PreDestroy
    public void close()
            throws SQLException
    {
        delegate.close();
    }
}
