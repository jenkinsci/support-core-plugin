/*
 * The MIT License
 *
 * Copyright (c) 2018, CloudBees, Inc.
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

package com.cloudbees.jenkins.support.util;

import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Eagerly loads and initializes classes.
 * Intended for a {@code static} block of a class which might be defined by a {@code hudson.remoting.RemoteClassLoader}
 * and then used from a thread that must not block on that loader.
 * Linking is lazy, so resolving a class reference on first use calls {@code loadClass},
 * which can be blocked on a monitor held by a thread waiting for a remote response that the calling thread would deliver
 * (for example when logging from {@code Channel.close}), or can fail altogether once the channel has been closed.
 */
@Restricted(NoExternalUse.class)
public final class Preloader {

    /**
     * Loads and initializes classes.
     * @param owner a class in the same loader as the classes to be loaded
     * @param types binary names of every class that {@code owner} (or whatever else needs them) might link against
     */
    public static void load(Class<?> owner, String... types) {
        ClassLoader loader = owner.getClassLoader();
        for (String type : types) {
            try {
                Class.forName(type, true, loader);
            } catch (ClassNotFoundException x) {
                throw new ExceptionInInitializerError(x);
            }
        }
    }

    private Preloader() {}
}
