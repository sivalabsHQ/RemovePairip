package com.sivalabs.rmpairip;

import android.content.Context;

import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.Annotation;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.MethodImplementation;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.Reference;
import org.jf.dexlib2.iface.reference.StringReference;
import org.jf.dexlib2.immutable.ImmutableDexFile;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.ImmutableMethodImplementation;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction10x;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * After the PairIP patch two checks can still be left in the app:
 *  - the LicenseCheck signature check ("Apk signature is invalid.")
 *  - the Play licensing paywall ("PAYWALL_INTENT" / a market://details redirect)
 * Both are plain methods that reference those strings - their body is replaced by return-void,
 * so the patched (re-signed) app starts without the signature popup and without the Play Store
 * redirect.
 */
public final class LicenseCheckStub {

    private static final String[] STUB_STRINGS = {
            "Apk signature is invalid.",
            "PAYWALL_INTENT",
            "market://details?id="
    };

    private LicenseCheckStub() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    private static boolean hit(Method m) {
        MethodImplementation impl = m.getImplementation();
        if (impl == null || !"V".equals(m.getReturnType())) return false;
        for (Instruction insn : impl.getInstructions()) {
            if (!(insn instanceof ReferenceInstruction)) continue;
            Reference r = ((ReferenceInstruction) insn).getReference();
            if (!(r instanceof StringReference)) continue;
            String str = ((StringReference) r).getString();
            for (String needle : STUB_STRINGS) {
                if (needle.equals(str)) return true;
            }
        }
        return false;
    }

    private static Method stubVoid(Method m) {
        int regs = 0;
        for (CharSequence t : m.getParameterTypes()) {
            String d = String.valueOf(t);
            regs += ("J".equals(d) || "D".equals(d)) ? 2 : 1;
        }
        if ((m.getAccessFlags() & 0x0008) == 0) regs++;
        // List<Instruction> (not List<ImmutableInstruction>) -> the (int, Iterable, List, Iterable)
        // ctor, which is the one the runtime dexlib2 has
        List<Instruction> insns = new ArrayList<>();
        insns.add(new ImmutableInstruction10x(Opcode.RETURN_VOID));
        ImmutableMethodImplementation impl = new ImmutableMethodImplementation(
                Math.max(regs, 1), insns, null, null);
        return new ImmutableMethod(m.getDefiningClass(), m.getName(), m.getParameters(),
                m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                m.getHiddenApiRestrictions(), impl);
    }

    private static final class StubbedClass implements ClassDef {
        private final ClassDef base;
        private final Map<String, Method> repl;

        StubbedClass(ClassDef base, Map<String, Method> repl) {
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
        public java.util.Set<? extends Annotation> getAnnotations() { return base.getAnnotations(); }
        public Iterable<? extends Field> getStaticFields() { return base.getStaticFields(); }
        public Iterable<? extends Field> getInstanceFields() { return base.getInstanceFields(); }
        public Iterable<? extends Field> getFields() { return base.getFields(); }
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

    /** @return number of stubbed methods (0 when nothing matched). */
    public static int apply(Context ctx, File apk) {
        try {
            Map<String, byte[]> dexes = new LinkedHashMap<>();
            Map<String, Boolean> stored = new LinkedHashMap<>();
            try (ZipFile z = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    if (n.startsWith("classes") && n.endsWith(".dex")) {
                        dexes.put(n, ApkFiles.readEntry(z, e));
                        stored.put(n, e.getMethod() == ZipEntry.STORED);
                    }
                }
            }
            dexes = DexScan.sortDexMap(dexes);
            int total = 0;
            File tmp = new File(ctx.getCacheDir(), "licstub.dex");
            for (Map.Entry<String, byte[]> d : dexes.entrySet()) {
                DexBackedDexFile dex = new DexBackedDexFile(Opcodes.forApi(24), d.getValue());
                List<ClassDef> classes = new ArrayList<>();
                boolean changed = false;
                for (ClassDef cd : dex.getClasses()) {
                    Map<String, Method> repl = new HashMap<>();
                    for (Method m : cd.getMethods()) {
                        // the classic PairIP SignatureCheck variant:
                        // Lcom/pairip/SignatureCheck;->verifyIntegrity(Landroid/content/Context;)V
                        boolean sigCheck = "verifyIntegrity".equals(m.getName())
                                && "V".equals(m.getReturnType())
                                && m.getParameterTypes().size() == 1
                                && "Landroid/content/Context;".equals(
                                        String.valueOf(m.getParameterTypes().get(0)))
                                && "Lcom/pairip/SignatureCheck;".equals(cd.getType())
                                && m.getImplementation() != null
                                && (m.getAccessFlags() & (0x0400 | 0x0100)) == 0; // not abstract/native
                        if (hit(m) || sigCheck) {
                            repl.put(m.getName() + "|" + m.getParameterTypes(), stubVoid(m));
                            total++;
                            changed = true;
                        }
                    }
                    classes.add(repl.isEmpty() ? cd : new StubbedClass(cd, repl));
                }
                if (!changed) continue;
                DexFileFactory.writeDexFile(tmp.getPath(),
                        new ImmutableDexFile(dex.getOpcodes(), classes));
                try (InputStream in = new FileInputStream(tmp)) {
                    d.setValue(readAll(in));
                }
            }
            tmp.delete();
            if (total == 0) return 0;
            File tmpApk = new File(ctx.getCacheDir(), "licstub.apk");
            try (ZipFile z = new ZipFile(apk);
                 OutputStream os = new FileOutputStream(tmpApk)) {
                ZipWriter zw = new ZipWriter(os);
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    String n = e.getName();
                    byte[] data = dexes.containsKey(n) ? dexes.get(n) : ApkFiles.readEntry(z, e);
                    boolean store = dexes.containsKey(n) ? stored.get(n) : e.getMethod() == ZipEntry.STORED;
                    zw.add(n, data, store);
                }
                zw.finish();
            }
            ApkFiles.replaceCopy(tmpApk, apk);
            tmpApk.delete();
            AppLog.log(ctx, "license check stubbed: " + total + " method(s)");
            return total;
        } catch (Throwable t) {
            AppLog.log(ctx, "license check stub failed: " + t);
            return 0;
        }
    }
}
