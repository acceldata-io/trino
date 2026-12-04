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
package io.trino.plugin.hive;

import com.google.common.collect.ImmutableList;
import io.airlift.units.DataSize;
import io.trino.filesystem.Location;
import io.trino.filesystem.TrinoFileSystem;
import io.trino.filesystem.memory.MemoryFileSystem;
import io.trino.plugin.hive.orc.OrcFileWriterFactory;
import io.trino.spi.Page;
import io.trino.spi.block.Block;
import io.trino.spi.block.BlockBuilder;
import io.trino.spi.type.TypeOperators;
import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static io.airlift.units.DataSize.Unit.BYTE;
import static io.airlift.units.DataSize.Unit.MEGABYTE;
import static io.trino.plugin.hive.HiveTestUtils.PAGE_SORTER;
import static io.trino.spi.connector.SortOrder.ASC_NULLS_FIRST;
import static io.trino.spi.type.BigintType.BIGINT;
import static org.assertj.core.api.Assertions.assertThat;

public class TestSortingFileWriter
{
    @Test
    public void testCommitSortsRowsThatFitInMemory()
            throws IOException
    {
        RecordingFileWriter output = new RecordingFileWriter();
        SortingFileWriter writer = newWriter(DataSize.of(1, MEGABYTE), output);

        writer.appendRows(page(3, 1, 2));
        writer.commit();

        assertThat(output.values()).containsExactly(1L, 2L, 3L);
    }

    @Test
    public void testCommitSortsRowsSpilledToTempFiles()
            throws IOException
    {
        RecordingFileWriter output = new RecordingFileWriter();
        SortingFileWriter writer = newWriter(DataSize.of(1, BYTE), output);

        writer.appendRows(page(5, 1));
        writer.appendRows(page(4, 2));
        writer.appendRows(page(3, 0));
        writer.commit();

        assertThat(output.values()).containsExactly(0L, 1L, 2L, 3L, 4L, 5L);
    }

    private static SortingFileWriter newWriter(DataSize maxMemory, FileWriter output)
    {
        TrinoFileSystem fileSystem = new MemoryFileSystem();
        return new SortingFileWriter(
                fileSystem,
                Location.of("memory:///temp/sort"),
                output,
                maxMemory,
                10,
                ImmutableList.of(BIGINT),
                ImmutableList.of(0),
                ImmutableList.of(ASC_NULLS_FIRST),
                PAGE_SORTER,
                new TypeOperators(),
                OrcFileWriterFactory::createOrcDataSink);
    }

    private static Page page(long... values)
    {
        BlockBuilder builder = BIGINT.createFixedSizeBlockBuilder(values.length);
        for (long value : values) {
            BIGINT.writeLong(builder, value);
        }
        return new Page(builder.build());
    }

    private static final class RecordingFileWriter
            implements FileWriter
    {
        private final List<Long> values = new ArrayList<>();

        List<Long> values()
        {
            return values;
        }

        @Override
        public long getWrittenBytes()
        {
            return 0;
        }

        @Override
        public long getMemoryUsage()
        {
            return 0;
        }

        @Override
        public void appendRows(Page dataPage)
        {
            Block block = dataPage.getBlock(0);
            for (int position = 0; position < dataPage.getPositionCount(); position++) {
                values.add(BIGINT.getLong(block, position));
            }
        }

        @Override
        public Closeable commit()
        {
            return () -> {};
        }

        @Override
        public void rollback() {}

        @Override
        public long getValidationCpuNanos()
        {
            return 0;
        }
    }
}
