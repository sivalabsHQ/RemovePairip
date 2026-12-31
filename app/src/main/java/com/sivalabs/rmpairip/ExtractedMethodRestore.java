package com.sivalabs.rmpairip;

import android.content.Context;

import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.Annotation;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.MethodImplementation;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.Reference;
import org.jf.dexlib2.immutable.ImmutableDexFile;
import org.jf.dexlib2.immutable.ImmutableMethod;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * sjshb57 "Restore extracted methods": a PairIP variant moves the real static method body into a
 * helper class named <Main>$c<digits> and leaves a stub in the main class that calls the helper
 * through java.lang.reflect.Method.invoke. The helper body is copied back into the stub method
 * and the helper class is dropped.
 */
public final class ExtractedMethodRestore {

    private ExtractedMethodRestore() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    private static boolean hasReflectInvoke(Method m) {
        if (m.getImplementation() == null) return false;
        for (Instruction ins : m.getImplementation().getInstructions()) {
            if (!(ins instanceof ReferenceInstruction)) continue;
            Reference ref = ((ReferenceInstruction) ins).getReference();
            if (ref instanceof MethodReference) {
                MethodReference mr = (MethodReference) ref;
                if ("Ljava/lang/reflect/Method;".equals(mr.getDefiningClass())
                        && "invoke".equals(mr.getName())) return true;
            }
        }
        return false;
    }

    private static String sig(Method m) {
        return m.getName() + m.getParameterTypes() + m.getReturnType();
    }

    /** wrapper that swaps one method implementation inside a class. */
    private static final class SwappedClass implements ClassDef {
        private final ClassDef base;
        private final Method oldM;
        private final Method newM;

        SwappedClass(ClassDef base, Method oldM, Method newM) {
            this.base = base;
            this.oldM = oldM;
            this.newM = newM;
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
        public Iterable<? extends Method> getDirectMethods() {
            List<Method> out = new ArrayList<>();
            for (Method m : base.getDirectMethods()) out.add(m == oldM || sig(m).equals(sig(oldM)) ? newM : m);
            return out;
        }
        public Iterable<? extends Method> getVirtualMethods() {
            List<Method> out = new ArrayList<>();
            for (Method m : base.getVirtualMethods()) out.add(sig(m).equals(sig(oldM)) ? newM : m);
            return out;
        }
        public Iterable<? extends Method> getMethods() {
            List<Method> out = new ArrayList<>();
            for (Method m : getDirectMethods()) out.add(m);
            for (Method m : getVirtualMethods()) out.add(m);
            return out;
        }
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
    }

    /** true when any other class of the dex still references this type. */
    private static boolean referencedOutside(String type,
            org.jf.dexlib2.dexbacked.DexBackedDexFile dex) {
        try {
            for (ClassDef c : dex.getClasses()) {
                if (c.getType().equals(type)) continue;
                if (type.equals(c.getSuperclass())) return true;
                for (String i : c.getInterfaces()) if (type.equals(i)) return true;
                for (Field f : c.getFields()) if (type.equals(f.getType())) return true;
                for (Method m : c.getMethods()) {
                    if (type.equals(m.getReturnType())) return true;
                    for (CharSequence p : m.getParameterTypes()) {
                        if (type.equals(p.toString())) return true;
                    }
                    if (m.getImplementation() == null) continue;
                    for (Instruction ins : m.getImplementation().getInstructions()) {
                        if (!(ins instanceof ReferenceInstruction)) continue;
                        Reference r = ((ReferenceInstruction) ins).getReference();
                        if (r instanceof org.jf.dexlib2.iface.reference.TypeReference
                                && type.equals(((org.jf.dexlib2.iface.reference.TypeReference) r)
                                .getType())) return true;
                        if (r instanceof MethodReference
                                && type.equals(((MethodReference) r).getDefiningClass())) return true;
                        if (r instanceof org.jf.dexlib2.iface.reference.FieldReference
                                && type.equals(((org.jf.dexlib2.iface.reference.FieldReference) r)
                                .getDefiningClass())) return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static int restore(Context ctx, File apk) {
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
            int restored = 0;
            for (Map.Entry<String, byte[]> d : dexes.entrySet()) {
                DexBackedDexFile dex = new DexBackedDexFile(Opcodes.forApi(24), d.getValue());
                Map<String, ClassDef> byType = new HashMap<>();
                for (ClassDef cd : dex.getClasses()) byType.put(cd.getType(), cd);
                List<ClassDef> outClasses = new ArrayList<>();
                boolean changed = false;
                for (ClassDef cd : dex.getClasses()) {
                    String t = cd.getType();
                    int idx = t.indexOf("$c");
                    if (idx < 0 || !t.endsWith(";")) {
                        outClasses.add(cd);
                        continue;
                    }
                    String digits = t.substring(idx + 2, t.length() - 1);
                    if (digits.isEmpty()) {
                        outClasses.add(cd);
                        continue;
                    }
                    boolean allDigits = true;
                    for (int i = 0; i < digits.length(); i++) {
                        if (!Character.isDigit(digits.charAt(i))) { allDigits = false; break; }
                    }
                    String mainType = t.substring(0, idx) + ";";
                    ClassDef main = allDigits ? byType.get(mainType) : null;
                    if (main == null) {
                        outClasses.add(cd);
                        continue;
                    }
                    // move each static helper method back into the stub of the main class
                    ClassDef curMain = main;
                    boolean used = false;
                    int helperMethods = 0, movedMethods = 0;
                    for (Method hm : cd.getDirectMethods()) {
                        if (hm.getImplementation() == null) continue;
                        helperMethods++;
                        for (Method mm : curMain.getDirectMethods()) {
                            if (!sig(mm).equals(sig(hm))) continue;
                            if (!hasReflectInvoke(mm)) continue;
                            Method replaced = new ImmutableMethod(mm.getDefiningClass(), mm.getName(),
                                    mm.getParameters(), mm.getReturnType(), mm.getAccessFlags(),
                                    mm.getAnnotations(), mm.getHiddenApiRestrictions(),
                                    hm.getImplementation());
                            curMain = new SwappedClass(curMain, mm, replaced);
                            restored++;
                            movedMethods++;
                            used = true;
                            break;
                        }
                    }
                    if (used) {
                        byType.put(mainType, curMain);
                        changed = true;
                    }
                    // drop the helper only when every method moved and nothing else uses it
                    boolean drop = used && helperMethods > 0 && movedMethods == helperMethods
                            && !referencedOutside(t, dex);
                    if (!drop) outClasses.add(cd);
                    // replace the main class in the output list (keep order)
                    for (int i = 0; i < outClasses.size(); i++) {
                        if (outClasses.get(i).getType().equals(mainType)) {
                            outClasses.set(i, curMain);
                        }
                    }
                    if (!outClasses.contains(curMain)) {
                        // main class may come later in the list - handled by the byType swap below
                    }
                }
                if (!changed) continue;
                // rebuild the class list with the swapped main classes
                List<ClassDef> finalList = new ArrayList<>();
                for (ClassDef cd : outClasses) {
                    ClassDef repl = byType.get(cd.getType());
                    finalList.add(repl != null && repl != cd ? repl : cd);
                }
                File out = new File(ctx.getCacheDir(), d.getKey());
                DexFileFactory.writeDexFile(out.getPath(),
                        new ImmutableDexFile(dex.getOpcodes(), finalList));
                try (InputStream in = new FileInputStream(out)) {
                    d.setValue(readAll(in));
                }
                out.delete();
            }
            if (restored == 0) return 0;
            File tmpApk = new File(ctx.getCacheDir(), "extracted.apk");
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
            AppLog.log(ctx, "extracted methods restored: " + restored);
            return restored;
        } catch (Throwable t) {
            AppLog.log(ctx, "extracted method restore failed: " + t);
            return 0;
        }
    }
}
