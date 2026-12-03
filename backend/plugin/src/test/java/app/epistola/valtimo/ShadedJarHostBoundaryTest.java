/*
 * Copyright 2025 Epistola.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package app.epistola.valtimo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassWriter;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;

/**
 * Relocation rewrites every mention of a shaded package in the plugin's bytecode, including the
 * descriptor of a call into the host. Valtimo's own {@code CaseDefinitionId.getVersionTag()} returns
 * its unshaded {@code org.semver4j.Semver}; once semver4j was relocated, the plugin's call to it was
 * rewritten to return {@code app.epistola.valtimo.shaded.semver4j.Semver}, a method Valtimo does not
 * have, and the admin page failed with a {@code NoSuchMethodError} in every host. Nothing in the
 * compiler or the unit tests sees it, because both run against the unrelocated classes.
 *
 * <p>So this reads the shaded jar itself: no field or method reference to a class outside the
 * plugin's own packages may carry a relocated type in its descriptor. A Valtimo method whose
 * signature names a library the plugin shades has to be reached without naming that type (as
 * {@code EpistolaAdminService} reads a case definition's version from its string form).
 */
class ShadedJarHostBoundaryTest {

    private static final String OWN_PACKAGE = "app/epistola/valtimo/";
    private static final String SHADED_PACKAGE = "app/epistola/valtimo/shaded/";

    private static final int CONSTANT_FIELDREF = 9;
    private static final int CONSTANT_METHODREF = 10;
    private static final int CONSTANT_INTERFACE_METHODREF = 11;

    @Test
    void noCallIntoTheHostCarriesARelocatedType() throws IOException {
        String jarPath = System.getProperty("epistola.shaded-jar");
        // Gradle always sets it (tasks.test); an IDE run without the shaded jar has nothing to check.
        assumeTrue(jarPath != null, "epistola.shaded-jar not set: run through Gradle");
        Path jar = Path.of(jarPath);
        assertThat(jar).as("shaded jar").exists();

        List<String> offenders = new ArrayList<>();
        int classes = 0;
        try (JarFile file = new JarFile(jar.toFile())) {
            for (JarEntry entry : file.stream().toList()) {
                if (!entry.getName().endsWith(".class") || !entry.getName().startsWith(OWN_PACKAGE)) {
                    continue;
                }
                classes++;
                try (InputStream in = file.getInputStream(entry)) {
                    offenders.addAll(hostReferencesWithRelocatedTypes(new ClassReader(in)));
                }
            }
        }

        assertThat(classes).as("plugin classes in %s", jar).isPositive();
        assertThat(offenders)
                .as("references into the host whose descriptor was rewritten to a relocated type; "
                        + "the host has no such member, so each fails with NoSuchMethodError/NoSuchFieldError")
                .isEmpty();
    }

    /** Proves the scan sees the defect it guards against, on classes built for the purpose. */
    @Test
    void theScanFindsARewrittenCallIntoTheHost_andOnlyThat() {
        String host = "com/ritense/valtimo/contract/case_/CaseDefinitionId";

        byte[] rewritten = classCalling(host, "getVersionTag", "()L" + SHADED_PACKAGE + "semver4j/Semver;");
        assertThat(hostReferencesWithRelocatedTypes(new ClassReader(rewritten)))
                .containsExactly("app/epistola/valtimo/Probe -> " + host
                        + ".getVersionTag()Lapp/epistola/valtimo/shaded/semver4j/Semver;");

        byte[] hostTypes = classCalling(host, "getVersionTag", "()Lorg/semver4j/Semver;");
        assertThat(hostReferencesWithRelocatedTypes(new ClassReader(hostTypes))).isEmpty();

        // The plugin's own use of a shaded library is what shading is for.
        byte[] ownUse = classCalling(SHADED_PACKAGE + "semver4j/Semver", "parse",
                "(Ljava/lang/String;)L" + SHADED_PACKAGE + "semver4j/Semver;");
        assertThat(hostReferencesWithRelocatedTypes(new ClassReader(ownUse))).isEmpty();
    }

    private static byte[] classCalling(String owner, String name, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, OWN_PACKAGE + "Probe", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_STATIC, "probe", "()V", null, null);
        method.visitCode();
        method.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, false);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(2, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    static List<String> hostReferencesWithRelocatedTypes(ClassReader reader) {
        List<String> found = new ArrayList<>();
        char[] buffer = new char[reader.getMaxStringLength()];
        for (int i = 1; i < reader.getItemCount(); i++) {
            int offset = reader.getItem(i);
            if (offset == 0) {
                continue; // the second slot of a long or double
            }
            int tag = reader.readByte(offset - 1);
            if (tag != CONSTANT_FIELDREF && tag != CONSTANT_METHODREF && tag != CONSTANT_INTERFACE_METHODREF) {
                continue;
            }
            String owner = reader.readClass(offset, buffer);
            if (owner.startsWith(OWN_PACKAGE) || owner.startsWith("[")) {
                continue;
            }
            int nameAndType = reader.getItem(reader.readUnsignedShort(offset + 2));
            String name = reader.readUTF8(nameAndType, buffer);
            String descriptor = reader.readUTF8(nameAndType + 2, buffer);
            if (descriptor.contains("L" + SHADED_PACKAGE)) {
                found.add(reader.getClassName() + " -> " + owner + "." + name + descriptor);
            }
        }
        return found;
    }
}
