package com.sivalabs.rmpairip;

import android.content.Context;

import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.Annotation;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.MethodImplementation;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.immutable.ImmutableClassDef;
import org.jf.dexlib2.immutable.ImmutableDexFile;
import org.jf.dexlib2.immutable.ImmutableMethod;
import org.jf.dexlib2.immutable.ImmutableMethodImplementation;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction10x;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction21c;
import org.jf.dexlib2.immutable.instruction.ImmutableInstruction3rc;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.immutable.reference.ImmutableStringReference;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * "Dump lib inject" (TechnoIndian/PairipJNI usage guide): adds
 *   System.loadLibrary("PairipDumper")
 * to com.pairip.application.Application.<clinit> and adds lib/<abi>/libPairipDumper.so for all
 * four ABIs. The app itself then writes the dump to /storage/emulated/0/MT2/dictionary/*.json
 * when it runs - install it with the signature check disabled (CorePatch / LSPosed).
 */
public final class DumpLibInject {

    private static final String TARGET_CLASS = "Lcom/pairip/application/Application;";
    private static final String LIB_NAME = "PairipDumper";

    /** last inject failure (null = the PairIP Application class was not found). */
    public static volatile String lastError;

    private DumpLibInject() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    /** number of register words the parameters (incl. this) occupy at the end of the frame. */
    private static int insSize(Method m) {
        int n = 0;
        for (CharSequence t : m.getParameterTypes()) {
            String d = String.valueOf(t);
            n += ("J".equals(d) || "D".equals(d)) ? 2 : 1;
        }
        if ((m.getAccessFlags() & 0x0008) == 0) n++; // this
        return n;
    }

    /**
     * Prepends System.loadLibrary("PairipDumper"). The register count is NOT increased (that
     * would shift the parameter block); a local register (undefined at method entry) is used as
     * the scratch register, and the try/catch addresses are shifted by the injected code size.
     * @return null when the method has no local register (cannot inject safely).
     */
    private static ImmutableMethodImplementation withLoadLibrary(Method m, MethodImplementation impl) {
        // the runtime dexlib2 (classes3.dex) only has the (String,String,Iterable,String) ctor -
        // the List overload of the compile-time dexlib2 does not exist there (NoSuchMethodError)
        Iterable<? extends CharSequence> loadParams =
                Collections.singletonList("Ljava/lang/String;");
        ImmutableMethodReference sysLoad = new ImmutableMethodReference("Ljava/lang/System;",
                "loadLibrary", loadParams, "V");
        ImmutableStringReference name = new ImmutableStringReference(LIB_NAME);
        List<Instruction> insns = new ArrayList<>();
        if (impl == null) return null; // abstract / native - nothing to inject into
        int locals = impl.getRegisterCount() - insSize(m);
        if (locals < 1) return null; // no free local - skip this method
        int r = 0; // a local register is undefined at method entry -> safe scratch
        insns.add(new ImmutableInstruction21c(Opcode.CONST_STRING, r, name));
        insns.add(new ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE, r, 1, sysLoad));
        int shift = 0;
        for (Instruction i : insns) shift += i.getCodeUnits();
        for (Instruction i : impl.getInstructions()) insns.add(i);
        List<org.jf.dexlib2.immutable.ImmutableTryBlock> tbs = new ArrayList<>();
        if (impl.getTryBlocks() != null) {
            for (org.jf.dexlib2.iface.TryBlock<? extends org.jf.dexlib2.iface.ExceptionHandler> tb
                    : impl.getTryBlocks()) {
                List<org.jf.dexlib2.immutable.ImmutableExceptionHandler> hs = new ArrayList<>();
                for (org.jf.dexlib2.iface.ExceptionHandler h : tb.getExceptionHandlers()) {
                    hs.add(new org.jf.dexlib2.immutable.ImmutableExceptionHandler(
                            h.getExceptionType(), h.getHandlerCodeAddress() + shift));
                }
                tbs.add(new org.jf.dexlib2.immutable.ImmutableTryBlock(
                        tb.getStartCodeAddress() + shift, tb.getCodeUnitCount(), hs));
            }
        }
        return new ImmutableMethodImplementation(impl.getRegisterCount(), insns,
                tbs.isEmpty() ? null : tbs, null);
    }

    /**
     * Prepends System.loadLibrary("PairipDumper") to an existing method of the PairIP
     * Application class (<clinit> / attachBaseContext / onCreate / <init> - the first one found).
     * @return true when the class was found and the call injected.
     */
    /**
     * ClassDef wrapper: delegates everything to the original and swaps the listed methods. A full
     * ImmutableClassDef copy of a 9k-class dex needs ~320 MB of heap (OutOfMemoryError on a
     * phone); this keeps the rewrite at ~120 MB.
     */
    private static final class RewrittenClass implements ClassDef {
        private final ClassDef base;
        private final java.util.Map<String, Method> repl;

        RewrittenClass(ClassDef base, java.util.Map<String, Method> repl) {
            this.base = base;
            this.repl = repl;
        }

        private static String key(Method m) {
            return m.getName() + "|" + m.getParameterTypes().toString();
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

    /** PairIP LicenseCheck strings: the signature check and the paywall (Play Store) response. */
    private static final String[] STUB_STRINGS = {
            "Apk signature is invalid.", "PAYWALL_INTENT"
    };

    /** true when the method body references one of the stub strings (and returns void). */
    private static String stubHit(Method m) {
        MethodImplementation impl = m.getImplementation();
        if (impl == null || !"V".equals(m.getReturnType())) return null;
        for (Instruction insn : impl.getInstructions()) {
            if (!(insn instanceof org.jf.dexlib2.iface.instruction.ReferenceInstruction)) continue;
            org.jf.dexlib2.iface.reference.Reference r =
                    ((org.jf.dexlib2.iface.instruction.ReferenceInstruction) insn).getReference();
            if (!(r instanceof org.jf.dexlib2.iface.reference.StringReference)) continue;
            String str = ((org.jf.dexlib2.iface.reference.StringReference) r).getString();
            for (String needle : STUB_STRINGS) {
                if (needle.equals(str)) return needle;
            }
        }
        return null;
    }

    /** Same method, body replaced by `return-void` (the PairIP signature / paywall check). */
    private static Method stubVoid(Method m) {
        int regs = 0;
        for (CharSequence t : m.getParameterTypes()) {
            String d = String.valueOf(t);
            regs += ("J".equals(d) || "D".equals(d)) ? 2 : 1;
        }
        if ((m.getAccessFlags() & 0x0008) == 0) regs++; // this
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

    private static boolean injectDex(File in, File out) throws Exception {
        DexBackedDexFile dex = org.jf.dexlib2.DexFileFactory.loadDexFile(in, Opcodes.forApi(24));
        boolean changed = false;
        List<ClassDef> classes = new ArrayList<>();
        for (ClassDef cd : dex.getClasses()) {
            java.util.Map<String, Method> repl = new java.util.HashMap<>();
            // 1) System.loadLibrary("PairipDumper") at the start of the PairIP Application method
            if (TARGET_CLASS.equals(cd.getType())) {
                Method chosen = null;
                ImmutableMethodImplementation chosenImpl = null;
                for (String nm : new String[]{"<clinit>", "attachBaseContext", "onCreate", "<init>"}) {
                    if (chosen != null) break;
                    for (Method m : cd.getDirectMethods()) {
                        if (!nm.equals(m.getName()) || m.getImplementation() == null) continue;
                        ImmutableMethodImplementation impl = withLoadLibrary(m, m.getImplementation());
                        if (impl != null) { chosen = m; chosenImpl = impl; break; }
                    }
                    if (chosen == null) {
                        for (Method m : cd.getVirtualMethods()) {
                            if (!nm.equals(m.getName()) || m.getImplementation() == null) continue;
                            ImmutableMethodImplementation impl = withLoadLibrary(m, m.getImplementation());
                            if (impl != null) { chosen = m; chosenImpl = impl; break; }
                        }
                    }
                }
                if (chosen != null) {
                    Method replaced = new ImmutableMethod(chosen.getDefiningClass(), chosen.getName(),
                            chosen.getParameters(), chosen.getReturnType(), chosen.getAccessFlags(),
                            chosen.getAnnotations(), chosen.getHiddenApiRestrictions(), chosenImpl);
                    repl.put(RewrittenClass.key(chosen), replaced);
                    changed = true;
                }
            }
            // 2) stub the PairIP LicenseCheck: the APK signature check (throws on our re-signed
            //    APK) and the paywall response (opens the Play Store page instead of running)
            for (Method m : cd.getDirectMethods()) {
                if (stubHit(m) != null) { repl.put(RewrittenClass.key(m), stubVoid(m)); changed = true; }
            }
            for (Method m : cd.getVirtualMethods()) {
                if (stubHit(m) != null) { repl.put(RewrittenClass.key(m), stubVoid(m)); changed = true; }
            }
            classes.add(repl.isEmpty() ? cd : new RewrittenClass(cd, repl));
        }
        if (!changed) return false;
        final java.util.Set<ClassDef> set = new java.util.LinkedHashSet<>(classes);
        org.jf.dexlib2.DexFileFactory.writeDexFile(out.getPath(),
                new org.jf.dexlib2.iface.DexFile() {
                    public java.util.Set<? extends ClassDef> getClasses() { return set; }
                    public Opcodes getOpcodes() { return dex.getOpcodes(); }
                    public java.util.List<org.jf.dexlib2.extra.DexMarker> getMarkers() { return null; }
                });
        return true;
    }

    /**
     * Writes a copy of the APK with the dump lib injected.
     * @return the output file or null when the PairIP Application class was not found.
     */
    public static File inject(Context ctx, File apk, File outApk) {
        lastError = null;
        File tmpDex = new File(ctx.getCacheDir(), "inject_tmp.dex");
        try {
            File dir = new File(ctx.getCacheDir(), "inject");
            dir.mkdirs();
            boolean injected = false;
            try (ZipFile z = new ZipFile(apk);
                 BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outApk))) {
                // ZipWriter: STORED entries get their size + crc-32 and 4 KB alignment.
                // java.util.zip.ZipOutputStream throws "STORED entry missing size, compressed
                // size, or crc-32" on the 446 STORED entries of a real APK.
                ZipWriter zw = new ZipWriter(bos);
                java.util.Set<String> have = new java.util.HashSet<>();
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory()) continue;
                    String n = e.getName();
                    byte[] data;
                    try (InputStream in = z.getInputStream(e)) {
                        data = readAll(in);
                    }
                    if (n.startsWith("classes") && n.endsWith(".dex")) {
                        File src = new File(dir, n);
                        try (OutputStream os = new FileOutputStream(src)) {
                            os.write(data);
                        }
                        if (injectDex(src, tmpDex)) {
                            try (InputStream in = new FileInputStream(tmpDex)) {
                                data = readAll(in);
                            }
                            injected = true;
                            AppLog.log(ctx, "dumplib inject: loadLibrary added in " + n);
                        }
                        src.delete();
                    }
                    zw.add(n, data, e.getMethod() == ZipEntry.STORED);
                    have.add(n);
                }
                if (injected) {
                    // only the ABIs the APK already ships (adding lib/x86 to an arm64-only apk
                    // makes the package advertise ABIs it cannot run), in device preference order
                    java.util.Set<String> apkAbis = new java.util.LinkedHashSet<>();
                    for (String n : have) {
                        if (n.startsWith("lib/") && n.endsWith(".so")) {
                            String[] parts = n.split("/");
                            if (parts.length == 3) apkAbis.add(parts[1]);
                        }
                    }
                    List<String> order = new java.util.ArrayList<>();
                    // device preference first, then the canonical order (x86_64, x86, arm64-v8a,
                    // armeabi-v7a), then anything else the APK ships (armeabi, riscv64 ...)
                    for (String abi : RmApp.abiOrder()) if (apkAbis.contains(abi)) order.add(abi);
                    for (String abi : RmApp.CANONICAL_ABIS) {
                        if (apkAbis.contains(abi) && !order.contains(abi)) order.add(abi);
                    }
                    for (String abi : apkAbis) if (!order.contains(abi)) order.add(abi);
                    for (String abi : order) {
                        String libName = "lib/" + abi + "/libPairipDumper.so";
                        if (have.contains(libName)) continue; // already injected (re-inject of an injected apk)
                        try (InputStream in = ctx.getAssets().open("pairipjni/" + abi + ".so")) {
                            byte[] lib = readAll(in);
                            // store=true: the target has extractNativeLibs=false, native libs must
                            // be uncompressed and 4 KB aligned or the install fails
                            zw.add(libName, lib, true);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                zw.finish();
            }
            tmpDex.delete();
            if (!injected) {
                outApk.delete();
                return null;
            }
            AppLog.log(ctx, "dumplib inject wrote " + outApk);
            return outApk;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            AppLog.log(ctx, "dumplib inject failed: " + t);
            return null;
        }
    }
}
