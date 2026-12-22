/*
 * The MIT License
 *
 * Copyright (c) 2013, CloudBees, Inc.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package com.cloudbees.jenkins.support;

import com.cloudbees.jenkins.support.util.Preloader;
import com.cloudbees.jenkins.support.util.StreamUtils;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.jenkins.lib.support_log_formatter.SupportLogFormatter;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FilenameFilter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Serializable;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import net.jcip.annotations.GuardedBy;

/**
 * A log handler that rotates files.
 *
 * @author Stephen Connolly
 */
public class SupportLogHandler extends Handler {

    /**
     * Every class that this one, and {@link StreamUtils}, link against.
     * This class may be defined by a {@code hudson.remoting.RemoteClassLoader} on an agent,
     * where {@link #publish} and {@link #close} may be called on the thread that dispatches Remoting commands.
     * It is too late to load any classes then; see {@link Preloader}.
     * {@code PreloadedTypesTest.supportLogHandler} checks that the list is complete.
     * The same goes for {@code invokedynamic}, so lambdas and string concatenation with {@code +} are avoided.
     */
    static final String[] PRELOADED_TYPES = {
        "com.cloudbees.jenkins.support.SupportLogHandler",
        "com.cloudbees.jenkins.support.SupportLogHandler$ByLastModified",
        "com.cloudbees.jenkins.support.SupportLogHandler$LogFileFilter",
        "com.cloudbees.jenkins.support.util.Preloader",
        "com.cloudbees.jenkins.support.util.StreamUtils",
        "io.jenkins.lib.support_log_formatter.SupportLogFormatter",
        "java.io.BufferedOutputStream",
        "java.io.Closeable",
        "java.io.File",
        "java.io.FileNotFoundException",
        "java.io.FileOutputStream",
        "java.io.FilenameFilter",
        "java.io.IOException",
        "java.io.OutputStream",
        "java.io.OutputStreamWriter",
        "java.io.Serializable",
        "java.io.Writer",
        "java.lang.Character",
        "java.lang.Class",
        "java.lang.IllegalStateException",
        "java.lang.Long",
        "java.lang.Math",
        "java.lang.Object",
        "java.lang.SecurityException",
        "java.lang.String",
        "java.lang.StringBuilder",
        "java.lang.Throwable",
        "java.nio.ByteBuffer",
        "java.nio.charset.Charset",
        "java.nio.charset.StandardCharsets",
        "java.text.SimpleDateFormat",
        "java.util.ArrayList",
        "java.util.Arrays",
        "java.util.Comparator",
        "java.util.Date",
        "java.util.List",
        "java.util.TimeZone",
        "java.util.concurrent.locks.Lock",
        "java.util.concurrent.locks.ReentrantLock",
        "java.util.logging.Formatter",
        "java.util.logging.Handler",
        "java.util.logging.LogRecord",
    };

    static {
        Preloader.load(SupportLogHandler.class, PRELOADED_TYPES);
    }

    private final Lock outputLock = new ReentrantLock();
    private final int fileSize;

    @GuardedBy("outputLock")
    private final LogRecord[] records;

    @GuardedBy("outputLock")
    private int position, count, fileCount;

    @GuardedBy("outputLock")
    private Writer writer;

    @GuardedBy("outputLock")
    private File logDirectry;

    private String logFilePrefix;
    private final SimpleDateFormat dateFormat;
    private final int maxFiles;

    public SupportLogHandler(int size, int fileSize, int maxFiles) {
        this.maxFiles = maxFiles;
        records = new LogRecord[size];
        position = 0;
        count = 0;
        fileCount = 0;
        this.fileSize = fileSize;
        setFormatter(new SupportLogFormatter());
        dateFormat = new SimpleDateFormat("yyyy-MM-dd_HH.mm.ss");
        dateFormat.setTimeZone(TimeZone.getTimeZone("UTC"));
    }

    public void setDirectory(File directory, String namePrefix) {
        outputLock.lock();
        try {
            logDirectry = directory;
            logFilePrefix = namePrefix;
            rollOver();
        } finally {
            outputLock.unlock();
        }
    }

    @Override
    public void publish(LogRecord record) {
        outputLock.lock();
        try {
            int maxCount = records.length;
            records[(position + count) % maxCount] = record;
            if (count == maxCount) {
                position = (position + 1) % maxCount;
            } else {
                count++;
            }
            if (isLoggable(record)) {
                if (writer != null) {
                    if (fileCount > fileSize) {
                        rollOver();
                    }
                    if (writer != null) {
                        try {
                            fileCount++;
                            writer.write(getFormatter().format(record));
                            flush();
                        } catch (IOException e) {
                            // ignore
                        }
                    }
                }
            }
        } finally {
            outputLock.unlock();
        }
    }

    @SuppressFBWarnings(value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE", justification = "Best effort")
    private void rollOver() {
        outputLock.lock();
        try {
            setFile(null);
            if (logDirectry != null) {
                setFile(new File(
                        logDirectry,
                        new StringBuilder(logFilePrefix)
                                .append('_')
                                .append(dateFormat.format(new Date()))
                                .append(".log")
                                .toString()));
                File[] files = logDirectry.listFiles(new LogFileFilter(logFilePrefix));
                if (files != null && files.length > maxFiles) {
                    Arrays.sort(files, new ByLastModified());
                    for (int i = 0; i < files.length - maxFiles; i++) {
                        files[i].delete();
                    }
                }
            }
        } catch (FileNotFoundException e) {
            // ignore
        } finally {
            outputLock.unlock();
        }
    }

    @Override
    public void flush() {
        outputLock.lock();
        try {
            if (writer != null) {
                try {
                    writer.flush();
                } catch (IOException e) {
                    // ignore
                }
            }
        } finally {
            outputLock.unlock();
        }
    }

    @Override
    public void close() throws SecurityException {
        outputLock.lock();
        try {
            if (writer != null) {
                StreamUtils.closeQuietly(writer);
                writer = null;
            }
        } finally {
            outputLock.unlock();
        }
    }

    public List<LogRecord> getRecent() {
        outputLock.lock();
        try {
            List<LogRecord> result = new ArrayList<LogRecord>(count);
            for (int i = 0; i < count; i++) {
                result.add(i, records[(position + i) % records.length]);
            }
            return result;
        } finally {
            outputLock.unlock();
        }
    }

    private void setWriter(Writer writer) {
        outputLock.lock();
        try (Writer oldWriter = this.writer) {
            if (oldWriter != null) {
                try {
                    oldWriter.flush();
                } catch (IOException e) {
                    // ignore
                }
            }
            this.writer = writer;
        } catch (IOException e) {
            // ignore
        } finally {
            outputLock.unlock();
        }
    }

    @SuppressFBWarnings(
            value = {"RV_RETURN_VALUE_IGNORED_BAD_PRACTICE"},
            justification = "Best effort")
    private void setFile(File file) throws FileNotFoundException {
        outputLock.lock();
        try {
            if (file == null) {
                setWriter(null);
                return;
            }
            final File parentFile = file.getParentFile();
            if (parentFile != null) {
                parentFile.mkdirs();
            }

            boolean success = false;
            FileOutputStream fos = null;
            BufferedOutputStream bos = null;
            OutputStreamWriter writer = null;
            try {
                fos = new FileOutputStream(file);
                bos = new BufferedOutputStream(fos);
                writer = new OutputStreamWriter(bos, StandardCharsets.UTF_8);
                setWriter(writer);
                fileCount = 0;
                success = true;
            } finally {
                if (!success) {
                    StreamUtils.closeQuietly(writer);
                    StreamUtils.closeQuietly(bos);
                    StreamUtils.closeQuietly(fos);
                }
            }
        } finally {
            outputLock.unlock();
        }
    }

    // Named classes rather than lambdas or anonymous classes so that PRELOADED_TYPES can refer to them.

    private static final class LogFileFilter implements FilenameFilter {
        private final String prefix;

        LogFileFilter(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public boolean accept(File dir, String name) {
            return name.startsWith(prefix) && name.endsWith(".log");
        }
    }

    private static final class ByLastModified implements Comparator<File>, Serializable {
        @Override
        public int compare(File o1, File o2) {
            return Long.compare(o1.lastModified(), o2.lastModified());
        }
    }
}
