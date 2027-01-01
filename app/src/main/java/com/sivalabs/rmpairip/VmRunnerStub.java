package com.sivalabs.rmpairip;

import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.MethodImplementation;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.immutable.ImmutableClassDef;
import org.jf.dexlib2.immutable.ImmutableDexFile;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.ImmutableMethodImplementation;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction10x;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction11x;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction21s;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction31i;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * After the PairIP patch some methods still call com.pairip.VMRunner.invoke (their class was not
 * in the dump JSON). VMRunner.invoke returns null, which crashes the app. Replace the body of
 * every such method with a default return for its return type (sjshb57 Pairip-Patches style).
 */
public final class VmRunnerStub {

    private VmRunnerStub() {}

    private static boolean callsVmRunner(MethodImplementation impl) {
        if (impl == null) return false;
        for (Instruction insn : impl.getInstructions()) {
            if (insn instanceof ReferenceInstruction) {
                Object ref = ((ReferenceInstruction) insn).getReference();
                if (ref instanceof MethodReference) {
                    MethodReference mr = (MethodReference) ref;
                    if ("Lcom/pairip/VMRunner;".equals(mr.getDefiningClass())
                            && "invoke".equals(mr.getName())) return true;
                }
            }
        }
        return false;
    }

    private static int insSize(Method m) {
        int n = ((m.getAccessFlags() & 0x8) != 0) ? 0 : 1;
        for (CharSequence p : m.getParameterTypes()) {
            String t = p.toString();
            n += ("J".equals(t) || "D".equals(t)) ? 2 : 1;
        }
        return n;
    }

    private static ImmutableMethodImplementation defaultReturn(String returnType, int ins) {
        List<Instruction> insns = new ArrayList<>();
        if ("V".equals(returnType)) {
            insns.add(new ImmutableInstruction10x(Opcode.RETURN_VOID));
            return new ImmutableMethodImplementation(Math.max(ins, 1), insns, null, null);
        }
        boolean wide = "J".equals(returnType) || "D".equals(returnType);
        int need = wide ? 2 : 1;
        int regs = Math.max(ins, need);
        int r = wide ? (regs - 2) : (regs - 1);
        if (wide) {
            insns.add(new ImmutableInstruction21s(Opcode.CONST_WIDE_16, r, 0));
            insns.add(new ImmutableInstruction11x(Opcode.RETURN_WIDE, r));
        } else if (returnType.startsWith("L") || returnType.startsWith("[")) {
            insns.add(new ImmutableInstruction31i(Opcode.CONST, r, 0));
            insns.add(new ImmutableInstruction11x(Opcode.RETURN_OBJECT, r));
        } else {
            insns.add(new ImmutableInstruction31i(Opcode.CONST, r, 0));
            insns.add(new ImmutableInstruction11x(Opcode.RETURN, r));
        }
        return new ImmutableMethodImplementation(regs, insns, null, null);
    }

    /** delegates to the original class and swaps only the stubbed methods (no full copy). */
    private static final class StubbedClass implements ClassDef {
        private final ClassDef base;
        private final java.util.Map<String, Method> repl;

        StubbedClass(ClassDef base, java.util.Map<String, Method> repl) {
            this.base = base;
            this.repl = repl;
        }

        private static String key(Method m) {
            return m.getName() + "|" + m.getParameterTypes();
        }

        public String getType() { return base.getType(); }
        public int getAccessFlags() { return base.getAccessFlags(); }
        public String getSuperclass() { return base.getSuperclass(); }
        public List<String> getInterfaces() { return base.getInterfaces(); }
        public String getSourceFile() { return base.getSourceFile(); }
        public java.util.Set<? extends org.jf.dexlib2.iface.Annotation> getAnnotations() {
            return base.getAnnotations();
        }
        public Iterable<? extends org.jf.dexlib2.iface.Field> getStaticFields() {
            return base.getStaticFields();
        }
        public Iterable<? extends org.jf.dexlib2.iface.Field> getInstanceFields() {
            return base.getInstanceFields();
        }
        public Iterable<? extends org.jf.dexlib2.iface.Field> getFields() { return base.getFields(); }
        public Iterable<? extends Method> getDirectMethods() { return swap(base.getDirectMethods()); }
        public Iterable<? extends Method> getVirtualMethods() { return swap(base.getVirtualMethods()); }
        public Iterable<? extends Method> getMethods() { return swap(base.getMethods()); }
        public int compareTo(CharSequence o) { return base.compareTo(o); }
        public int length() { return base.length(); }
        public char charAt(int i) { return base.charAt(i); }
        public CharSequence subSequence(int a, int b) { return base.subSequence(a, b); }
        public boolean equals(Object o) { return base.equals(o); }
        public int hashCode() { return base.hashCode(); }
        public void validateReference()
                throws org.jf.dexlib2.iface.reference.Reference.InvalidReferenceException {
            base.validateReference();
        }

        private Iterable<? extends Method> swap(Iterable<? extends Method> in) {
            List<Method> out = new ArrayList<>();
            for (Method m : in) {
                Method r = repl.get(key(m));
                out.add(r != null ? r : m);
            }
            return out;
        }
    }

    private static int stubDex(File in, File out) throws Exception {
        DexBackedDexFile dex = DexFileFactory.loadDexFile(in, Opcodes.forApi(24));
        List<ClassDef> classes = new ArrayList<>();
        int stubbed = 0;
        for (ClassDef cd : dex.getClasses()) {
            java.util.Map<String, Method> repl = new java.util.HashMap<>();
            for (Method m : cd.getMethods()) {
                if (!callsVmRunner(m.getImplementation())) continue;
                repl.put(m.getName() + "|" + m.getParameterTypes(),
                        new ImmutableMethod(m.getDefiningClass(), m.getName(), m.getParameters(),
                                m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                                m.getHiddenApiRestrictions(),
                                defaultReturn(m.getReturnType(), insSize(m))));
                stubbed++;
            }
            classes.add(repl.isEmpty() ? cd : new StubbedClass(cd, repl));
        }
        if (stubbed == 0) return 0; // nothing to write
        DexFileFactory.writeDexFile(out.getPath(), new ImmutableDexFile(dex.getOpcodes(), classes));
        return stubbed;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    /**
     * Rewrites the patched APK: every dex whose methods still call VMRunner.invoke is rewritten
     * with those methods stubbed.
     * @return number of stubbed methods (0 = nothing to do)
     */
    public static int stub(android.content.Context ctx, File apk) {
        try {
            File dir = new File(ctx.getCacheDir(), "vmstub");
            if (dir.exists()) deleteTree(dir);
            dir.mkdirs();
            List<String> replaced = new ArrayList<>();
            int total = 0;
            try (ZipFile z = new ZipFile(apk)) {
                for (String n : DexScan.dexNames(z)) {
                    ZipEntry e = z.getEntry(n);
                    if (e == null) continue;
                    File src = new File(dir, n);
                    try (InputStream in = z.getInputStream(e);
                         OutputStream os = new FileOutputStream(src)) {
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                    }
                    File dst = new File(dir, "new_" + n);
                    int c = stubDex(src, dst);
                    if (c > 0) {
                        total += c;
                        replaced.add(n);
                    } else {
                        dst.delete();
                    }
                    src.delete();
                    System.gc();
                }
            }
            if (total == 0) return 0;

            File tmp = new File(apk.getParentFile(), apk.getName() + ".tmp");
            try (ZipFile z = new ZipFile(apk);
                 java.io.OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) {
                ZipWriter zw = new ZipWriter(os);
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory()) continue;
                    String n = e.getName();
                    byte[] data;
                    if (replaced.contains(n)) {
                        try (InputStream in = new java.io.FileInputStream(new File(dir, "new_" + n))) {
                            data = readAll(in);
                        }
                    } else {
                        try (InputStream in = z.getInputStream(e)) {
                            data = readAll(in);
                        }
                    }
                    zw.add(n, data, e.getMethod() == ZipEntry.STORED);
                }
                zw.finish();
            }
            if (ApkFiles.replace(tmp, apk)) {
                AppLog.log(ctx, "VMRunner stub: " + total + " methods in " + replaced);
                return total;
            }
            AppLog.log(ctx, "VMRunner stub: replace failed - new file kept at "
                    + tmp.getAbsolutePath());
        } catch (Throwable t) {
            AppLog.log(ctx, "VMRunner stub failed: " + t);
        }
        return 0;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] c = f.listFiles();
        if (c != null) for (File x : c) deleteTree(x);
        f.delete();
    }
}
