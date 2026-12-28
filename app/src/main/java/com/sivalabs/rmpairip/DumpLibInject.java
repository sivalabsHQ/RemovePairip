package com.sivalabs.rmpairip;

import android.content.Context;

import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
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
    private static final String[] ABIS = {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"};

    private DumpLibInject() {}

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    private static ImmutableMethodImplementation withLoadLibrary(MethodImplementation impl) {
        ImmutableMethodReference sysLoad = new ImmutableMethodReference("Ljava/lang/System;",
                "loadLibrary", Collections.singletonList("Ljava/lang/String;"), "V");
        ImmutableStringReference name = new ImmutableStringReference(LIB_NAME);
        List<Instruction> insns = new ArrayList<>();
        int regs;
        if (impl == null) {
            regs = 1;
            insns.add(new ImmutableInstruction21c(Opcode.CONST_STRING, 0, name));
            insns.add(new ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE, 0, 1, sysLoad));
            insns.add(new ImmutableInstruction10x(Opcode.RETURN_VOID));
            return new ImmutableMethodImplementation(regs, insns, null, null);
        }
        regs = impl.getRegisterCount() + 1;
        int r = regs - 1;
        insns.add(new ImmutableInstruction21c(Opcode.CONST_STRING, r, name));
        insns.add(new ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE, r, 1, sysLoad));
        for (Instruction i : impl.getInstructions()) insns.add(i);
        return new ImmutableMethodImplementation(regs, insns, impl.getTryBlocks(),
                impl.getDebugItems());
    }

    private static boolean isTargetName(String name) {
        return "<clinit>".equals(name) || "attachBaseContext".equals(name)
                || "onCreate".equals(name) || "<init>".equals(name);
    }

    /**
     * Prepends System.loadLibrary("PairipDumper") to an existing method of the PairIP
     * Application class (<clinit> / attachBaseContext / onCreate / <init> - the first one found).
     * @return true when the class was found and the call injected.
     */
    private static boolean injectDex(File in, File out) throws Exception {
        DexBackedDexFile dex = org.jf.dexlib2.DexFileFactory.loadDexFile(in, Opcodes.forApi(24));
        boolean changed = false;
        List<ClassDef> classes = new ArrayList<>();
        for (ClassDef cd : dex.getClasses()) {
            if (changed || !TARGET_CLASS.equals(cd.getType())) {
                classes.add(cd);
                continue;
            }
            Method chosen = null;
            for (String nm : new String[]{"<clinit>", "attachBaseContext", "onCreate", "<init>"}) {
                for (Method m : cd.getDirectMethods()) {
                    if (nm.equals(m.getName()) && m.getImplementation() != null) { chosen = m; break; }
                }
                if (chosen == null) {
                    for (Method m : cd.getVirtualMethods()) {
                        if (nm.equals(m.getName()) && m.getImplementation() != null) { chosen = m; break; }
                    }
                }
                if (chosen != null) break;
            }
            if (chosen == null) {
                classes.add(cd);
                continue;
            }
            final String chosenName = chosen.getName();
            final String chosenDesc = chosen.getParameterTypes().toString();
            boolean replaced = false;
            List<Method> direct = new ArrayList<>();
            for (Method m : cd.getDirectMethods()) {
                boolean hit = !replaced && chosenName.equals(m.getName())
                        && chosenDesc.equals(m.getParameterTypes().toString());
                if (hit) replaced = true;
                direct.add(hit ? new ImmutableMethod(m.getDefiningClass(), m.getName(),
                        m.getParameters(), m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                        m.getHiddenApiRestrictions(), withLoadLibrary(m.getImplementation())) : m);
            }
            List<Method> virt = new ArrayList<>();
            for (Method m : cd.getVirtualMethods()) {
                boolean hit = !replaced && chosenName.equals(m.getName())
                        && chosenDesc.equals(m.getParameterTypes().toString());
                if (hit) replaced = true;
                virt.add(hit ? new ImmutableMethod(m.getDefiningClass(), m.getName(),
                        m.getParameters(), m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                        m.getHiddenApiRestrictions(), withLoadLibrary(m.getImplementation())) : m);
            }
            if (!replaced) {
                classes.add(cd);
                continue;
            }
            classes.add(new ImmutableClassDef(cd.getType(), cd.getAccessFlags(),
                    cd.getSuperclass(), cd.getInterfaces(), cd.getSourceFile(),
                    cd.getAnnotations(), cd.getStaticFields(), cd.getInstanceFields(),
                    direct, virt));
            changed = true;
        }
        if (!changed) return false;
        org.jf.dexlib2.DexFileFactory.writeDexFile(out.getPath(),
                new ImmutableDexFile(dex.getOpcodes(), classes));
        return true;
    }

    /**
     * Writes a copy of the APK with the dump lib injected.
     * @return the output file or null when the PairIP Application class was not found.
     */
    public static File inject(Context ctx, File apk, File outApk) {
        File tmpDex = new File(ctx.getCacheDir(), "inject_tmp.dex");
        try {
            File dir = new File(ctx.getCacheDir(), "inject");
            dir.mkdirs();
            boolean injected = false;
            try (ZipFile z = new ZipFile(apk);
                 BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outApk))) {
                java.util.zip.ZipOutputStream zout = new java.util.zip.ZipOutputStream(bos);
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
                    ZipEntry ne = new ZipEntry(n);
                    ne.setMethod(e.getMethod());
                    ne.setTime(e.getTime());
                    zout.putNextEntry(ne);
                    zout.write(data);
                    zout.closeEntry();
                }
                if (injected) {
                    for (String abi : ABIS) {
                        try (InputStream in = ctx.getAssets().open("pairipjni/" + abi + ".so")) {
                            byte[] lib = readAll(in);
                            ZipEntry le = new ZipEntry("lib/" + abi + "/libPairipDumper.so");
                            le.setMethod(ZipEntry.DEFLATED);
                            zout.putNextEntry(le);
                            zout.write(lib);
                            zout.closeEntry();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                zout.close();
            }
            tmpDex.delete();
            if (!injected) {
                outApk.delete();
                return null;
            }
            AppLog.log(ctx, "dumplib inject wrote " + outApk);
            return outApk;
        } catch (Throwable t) {
            AppLog.log(ctx, "dumplib inject failed: " + t);
            return null;
        }
    }
}
