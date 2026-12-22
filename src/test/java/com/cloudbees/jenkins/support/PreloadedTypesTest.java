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

package com.cloudbees.jenkins.support;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;

import com.cloudbees.jenkins.support.util.StreamUtils;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URISyntaxException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * Checks that handlers preload every class they link against, since a class missing from the list
 * would be resolved lazily, possibly on a thread (or at a time) when that cannot work.
 * @see com.cloudbees.jenkins.support.util.Preloader
 */
class PreloadedTypesTest {

    @Test
    void supportLogHandler() throws Exception {
        assertPreloaded(SupportLogHandler.PRELOADED_TYPES, SupportLogHandler.class, StreamUtils.class);
    }

    @Test
    void customHandler() throws Exception {
        Class<?> handler = Class.forName("com.cloudbees.jenkins.support.impl.CustomLogs$CustomHandler");
        Field field = handler.getDeclaredField("PRELOADED_TYPES");
        field.setAccessible(true);
        assertPreloaded((String[]) field.get(null), handler);
    }

    /** @param roots classes (and their nested classes) whose own links are checked */
    private static void assertPreloaded(String[] preloaded, Class<?>... roots) throws Exception {
        Set<String> linked = new TreeSet<>();
        List<String> invokedynamic = new ArrayList<>();
        for (Class<?> root : roots) {
            for (Path classFile : classFiles(root)) {
                scan(classFile, linked, invokedynamic);
            }
        }
        linked.removeAll(Arrays.asList(preloaded));
        // Not retained at runtime:
        linked.removeIf(type -> type.startsWith("edu.umd.cs.findbugs.annotations.")
                || type.startsWith("net.jcip.annotations.")
                || type.startsWith("org.kohsuke.accmod."));
        assertThat("types to add to PRELOADED_TYPES", linked, empty());
        assertThat("lambdas and string concatenation would be linked lazily", invokedynamic, empty());
    }

    /** Class files for a class and its nested classes. */
    private static List<Path> classFiles(Class<?> root) throws URISyntaxException, IOException {
        String simpleBinaryName = root.getName().substring(root.getPackageName().length() + 1);
        Path dir = Paths.get(
                        root.getProtectionDomain().getCodeSource().getLocation().toURI())
                .resolve(root.getPackageName().replace('.', '/'));
        List<Path> result = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, simpleBinaryName + "*.class")) {
            stream.forEach(result::add);
        }
        return result;
    }

    /** Collects binary names of all classes referenced from a class file: ASM reports each one to a {@link Remapper}. */
    private static void scan(Path classFile, Set<String> types, List<String> invokedynamic) throws IOException {
        Remapper collector = new Remapper(Opcodes.ASM9) {
            @Override
            public String map(String internalName) {
                types.add(internalName.replace('/', '.'));
                return internalName;
            }
        };
        ClassVisitor detector = new ClassVisitor(Opcodes.ASM9, new ClassWriter(0)) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, desc, sig, ex)) {
                    @Override
                    public void visitInvokeDynamicInsn(String n, String d, Handle bsm, Object... args) {
                        invokedynamic.add(classFile.getFileName() + "." + name + " calls " + n);
                        super.visitInvokeDynamicInsn(n, d, bsm, args);
                    }
                };
            }
        };
        try (InputStream in = Files.newInputStream(classFile)) {
            // The ClassWriter delegate just ensures that method bodies are visited.
            new ClassReader(in).accept(new ClassRemapper(detector, collector), 0);
        }
    }
}
