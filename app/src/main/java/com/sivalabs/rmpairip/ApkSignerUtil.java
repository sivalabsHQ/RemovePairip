package com.sivalabs.rmpairip;

import android.content.Context;

import com.android.apksig.ApkSigner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Collections;
import java.util.List;

/** In-app APK signing (apksig v2/v3) with the bundled debug key - no other app needed. */
public final class ApkSignerUtil {

    private ApkSignerUtil() {}

    private static byte[] asset(Context ctx, String name) throws Exception {
        try (InputStream in = ctx.getAssets().open(name)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
            return bos.toByteArray();
        }
    }

    public static File sign(Context ctx, File inApk, File outApk) {
        try {
            PrivateKey pk = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(asset(ctx, "sign_key.der")));
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(asset(ctx, "sign_cert.der")));
            List<X509Certificate> certs = Collections.singletonList(cert);
            ApkSigner.SignerConfig cfg =
                    new ApkSigner.SignerConfig.Builder("debug", pk, certs).build();
            ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(cfg))
                    .setInputApk(inApk)
                    .setOutputApk(outApk)
                    .setV1SigningEnabled(false)
                    .setV2SigningEnabled(true)
                    .setV3SigningEnabled(true)
                    .build();
            signer.sign();
            AppLog.log(ctx, "signed " + outApk.getName());
            return outApk;
        } catch (Throwable t) {
            AppLog.log(ctx, "sign failed: " + t);
            return null;
        }
    }
}
