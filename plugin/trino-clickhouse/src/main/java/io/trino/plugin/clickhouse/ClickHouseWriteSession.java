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

import io.trino.spi.TrinoException;

import java.util.Optional;
import java.util.concurrent.Callable;

import static io.trino.plugin.jdbc.JdbcErrorCode.JDBC_ERROR;
import static java.util.Objects.requireNonNull;

/**
 * Write connections for one Trino query share a ClickHouse {@code session_id} so a
 * {@code CREATE TEMPORARY TABLE} stays visible to later page sinks and the final insert.
 * Reads do not enter the session.
 */
final class ClickHouseWriteSession
{
    static final String SESSION_TIMEOUT_SECONDS = "3600";

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private ClickHouseWriteSession() {}

    static Optional<String> current()
    {
        return Optional.ofNullable(CURRENT.get());
    }

    static String sessionId(String queryId)
    {
        requireNonNull(queryId, "queryId is null");
        return "trino_" + queryId.replaceAll("[^A-Za-z0-9_]", "_");
    }

    static <T> T call(String queryId, Callable<T> action)
    {
        String previous = CURRENT.get();
        CURRENT.set(sessionId(queryId));
        try {
            return action.call();
        }
        catch (RuntimeException e) {
            throw e;
        }
        catch (Exception e) {
            throw new TrinoException(JDBC_ERROR, e);
        }
        finally {
            if (previous == null) {
                CURRENT.remove();
            }
            else {
                CURRENT.set(previous);
            }
        }
    }
}
