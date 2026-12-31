package com.sivalabs.rmpairip;

import android.content.Context;

import org.jf.dexlib2.DexFileFactory;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.FieldReference;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.Reference;
import org.jf.dexlib2.iface.reference.TypeReference;
import org.jf.dexlib2.immutable.ImmutableDexFile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * sjshb57 "Remove pairip protection": after the VMRunner translation and the manifest fix the
 * leftover com.pairip.* classes are dead weight - delete every one that no other class still
 * references (type / superclass / interface / field / method / instruction references).
 * Also detects the com.aantik.vmrunnerlogger (ObjectLogger) variant of the same protection.
 */
public final class PairipClassCleanup {

    private static final String PAIRIP = "Lcom/pairip/";
    private static final String OBJECT_LOGGER = "Lcom/aantik/vmrunnerlogger/";

    private PairipClassCleanup() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    private static boolean isPairip(String type) {
        return type != null && (type.startsWith(PAIRIP) || type.startsWith(OBJECT_LOGGER));
    }

    /** annotation types and the type values inside their elements. */
    private static void addAnnotationRefs(Iterable<? extends org.jf.dexlib2.iface.Annotation> anns,
                                          Set<String> out) {
        if (anns == null) return;
        for (org.jf.dexlib2.iface.Annotation a : anns) {
            out.add(a.getType());
            for (org.jf.dexlib2.iface.AnnotationElement el : a.getElements()) {
                addEncodedValue(el.getValue(), out);
            }
        }
    }

    private static void addEncodedValue(org.jf.dexlib2.iface.value.EncodedValue v, Set<String> out) {
        if (v instanceof org.jf.dexlib2.iface.value.TypeEncodedValue) {
            out.add(((org.jf.dexlib2.iface.value.TypeEncodedValue) v).getValue());
        } else if (v instanceof org.jf.dexlib2.iface.value.ArrayEncodedValue) {
            for (org.jf.dexlib2.iface.value.EncodedValue e
                    : ((org.jf.dexlib2.iface.value.ArrayEncodedValue) v).getValue()) {
                addEncodedValue(e, out);
            }
        } else if (v instanceof org.jf.dexlib2.iface.value.AnnotationEncodedValue) {
            org.jf.dexlib2.iface.value.AnnotationEncodedValue ae =
                    (org.jf.dexlib2.iface.value.AnnotationEncodedValue) v;
            out.add(ae.getType());
            for (org.jf.dexlib2.iface.AnnotationElement el : ae.getElements()) {
                addEncodedValue(el.getValue(), out);
            }
        }
    }

    private static void collectRefs(ClassDef cd, Set<String> out) {
        if (cd.getSuperclass() != null) out.add(cd.getSuperclass());
        for (String i : cd.getInterfaces()) out.add(i);
        for (Field f : cd.getStaticFields()) out.add(f.getType());
        for (Field f : cd.getInstanceFields()) out.add(f.getType());
        addAnnotationRefs(cd.getAnnotations(), out);
        for (Field f : cd.getFields()) addAnnotationRefs(f.getAnnotations(), out);
        for (Method m : cd.getMethods()) {
            out.add(m.getReturnType());
            for (CharSequence p : m.getParameterTypes()) out.add(p.toString());
            addAnnotationRefs(m.getAnnotations(), out);
            if (m.getImplementation() == null) continue;
            // catch clause types (catch (Lcom/pairip/X;) ) are references too
            if (m.getImplementation().getTryBlocks() != null) {
                for (org.jf.dexlib2.iface.TryBlock<? extends org.jf.dexlib2.iface.ExceptionHandler> tb
                        : m.getImplementation().getTryBlocks()) {
                    for (org.jf.dexlib2.iface.ExceptionHandler h : tb.getExceptionHandlers()) {
                        if (h.getExceptionType() != null) out.add(h.getExceptionType());
                    }
                }
            }
            for (Instruction ins : m.getImplementation().getInstructions()) {
                if (!(ins instanceof ReferenceInstruction)) continue;
                Reference ref = ((ReferenceInstruction) ins).getReference();
                if (ref instanceof TypeReference) out.add(((TypeReference) ref).getType());
                else if (ref instanceof MethodReference) {
                    MethodReference mr = (MethodReference) ref;
                    out.add(mr.getDefiningClass());
                    out.add(mr.getReturnType());
                    for (CharSequence p : mr.getParameterTypes()) out.add(p.toString());
                } else if (ref instanceof FieldReference) {
                    FieldReference fr = (FieldReference) ref;
                    out.add(fr.getDefiningClass());
                    out.add(fr.getType());
                }
            }
        }
    }

    /** @return number of classes removed (0 when nothing to do). */
    public static int removeUnused(Context ctx, File apk) {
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
            if (dexes.isEmpty()) return 0;

            // all pairip types + what the rest of the app references
            Set<String> pairipTypes = new LinkedHashSet<>();
            Set<String> referencedFromOutside = new HashSet<>();
            boolean objectLogger = false;
            for (Map.Entry<String, byte[]> d : dexes.entrySet()) {
                DexBackedDexFile dex = new DexBackedDexFile(Opcodes.forApi(24), d.getValue());
                for (ClassDef cd : dex.getClasses()) {
                    if (isPairip(cd.getType())) {
                        pairipTypes.add(cd.getType());
                        if (cd.getType().startsWith(OBJECT_LOGGER)) objectLogger = true;
                    }
                }
            }
            if (objectLogger) AppLog.log(ctx, "pairip: com.aantik.vmrunnerlogger (ObjectLogger) variant found");
            if (pairipTypes.isEmpty()) return 0;

            for (Map.Entry<String, byte[]> d : dexes.entrySet()) {
                DexBackedDexFile dex = new DexBackedDexFile(Opcodes.forApi(24), d.getValue());
                for (ClassDef cd : dex.getClasses()) {
                    if (isPairip(cd.getType())) continue;
                    collectRefs(cd, referencedFromOutside);
                }
            }
            Set<String> removable = new LinkedHashSet<>();
            for (String t : pairipTypes) {
                if (!referencedFromOutside.contains(t)) removable.add(t);
            }
            if (removable.isEmpty()) {
                AppLog.log(ctx, "pairip classes: " + pairipTypes.size() + " kept (still referenced)");
                return 0;
            }

            // rebuild the dexes that hold removable classes
            int removed = 0;
            File tmpDir = new File(ctx.getCacheDir(), "pairipcls");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            for (Map.Entry<String, byte[]> d : dexes.entrySet()) {
                DexBackedDexFile dex = new DexBackedDexFile(Opcodes.forApi(24), d.getValue());
                List<ClassDef> keep = new ArrayList<>();
                boolean changed = false;
                for (ClassDef cd : dex.getClasses()) {
                    if (removable.contains(cd.getType())) {
                        changed = true;
                        removed++;
                    } else {
                        keep.add(cd);
                    }
                }
                if (!changed) continue;
                File out = new File(tmpDir, d.getKey());
                DexFileFactory.writeDexFile(out.getPath(),
                        new ImmutableDexFile(dex.getOpcodes(), keep));
                try (InputStream in = new FileInputStream(out)) {
                    d.setValue(readAll(in));
                }
                out.delete();
            }
            if (removed == 0) return 0;

            // rewrite the apk with the new dexes
            File tmpApk = new File(ctx.getCacheDir(), "pairipcls.apk");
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
            AppLog.log(ctx, "pairip classes removed: " + removed + " of " + pairipTypes.size());
            return removed;
        } catch (Throwable t) {
            AppLog.log(ctx, "pairip class cleanup failed: " + t);
            return 0;
        }
    }
}
