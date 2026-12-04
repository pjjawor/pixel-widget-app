/*
 * Połączenie z debugowaniem bezprzewodowym tego telefonu (biblioteka libadb-android, Apache-2.0).
 * Generowanie klucza i certyfikatu na wzór przykładu z libadb-android (SPDX: GPL-3.0-or-later OR Apache-2.0).
 */
package com.pixelwidget.shell;

import android.content.Context;
import android.os.Build;
import android.sun.security.x509.AlgorithmId;
import android.sun.security.x509.CertificateAlgorithmId;
import android.sun.security.x509.CertificateExtensions;
import android.sun.security.x509.CertificateIssuerName;
import android.sun.security.x509.CertificateSerialNumber;
import android.sun.security.x509.CertificateSubjectName;
import android.sun.security.x509.CertificateValidity;
import android.sun.security.x509.CertificateVersion;
import android.sun.security.x509.CertificateX509Key;
import android.sun.security.x509.KeyIdentifier;
import android.sun.security.x509.PrivateKeyUsageExtension;
import android.sun.security.x509.SubjectKeyIdentifierExtension;
import android.sun.security.x509.X500Name;
import android.sun.security.x509.X509CertImpl;
import android.sun.security.x509.X509CertInfo;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.Random;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;

public final class AdbManager extends AbsAdbConnectionManager {
    private static AdbManager instance;

    public static synchronized AdbManager get(Context ctx) throws Exception {
        if (instance == null) {
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("L");
                } catch (Throwable ignored) {
                }
            }
            instance = new AdbManager(ctx.getApplicationContext());
        }
        return instance;
    }

    private final PrivateKey privateKey;
    private final Certificate certificate;

    private AdbManager(Context ctx) throws Exception {
        setApi(Build.VERSION.SDK_INT);
        setTimeout(10, java.util.concurrent.TimeUnit.SECONDS);
        File dir = new File(ctx.getFilesDir(), "adb");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File keyFile = new File(dir, "private.key");
        File certFile = new File(dir, "cert.der");
        PrivateKey pk = null;
        Certificate cert = null;
        if (keyFile.exists() && certFile.exists()) {
            try {
                pk = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile.toPath())));
                cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(Files.readAllBytes(certFile.toPath())));
            } catch (Throwable t) {
                pk = null;
                cert = null;
            }
        }
        if (pk == null || cert == null) {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048, SecureRandom.getInstance("SHA1PRNG"));
            KeyPair kp = g.generateKeyPair();
            PublicKey pub = kp.getPublic();
            pk = kp.getPrivate();
            String alg = "SHA512withRSA";
            Date notBefore = new Date();
            Date notAfter = new Date(System.currentTimeMillis() + 3650L * 86400000L);
            CertificateExtensions ext = new CertificateExtensions();
            ext.set("SubjectKeyIdentifier", new SubjectKeyIdentifierExtension(new KeyIdentifier(pub).getIdentifier()));
            X500Name name = new X500Name("CN=Pixel Widget");
            ext.set("PrivateKeyUsage", new PrivateKeyUsageExtension(notBefore, notAfter));
            X509CertInfo info = new X509CertInfo();
            info.set("version", new CertificateVersion(2));
            info.set("serialNumber", new CertificateSerialNumber(new Random().nextInt() & Integer.MAX_VALUE));
            info.set("algorithmID", new CertificateAlgorithmId(AlgorithmId.get(alg)));
            info.set("subject", new CertificateSubjectName(name));
            info.set("key", new CertificateX509Key(pub));
            info.set("validity", new CertificateValidity(notBefore, notAfter));
            info.set("issuer", new CertificateIssuerName(name));
            info.set("extensions", ext);
            X509CertImpl impl = new X509CertImpl(info);
            impl.sign(pk, alg);
            cert = impl;
            try (FileOutputStream o = new FileOutputStream(keyFile)) {
                o.write(pk.getEncoded());
            }
            try (FileOutputStream o = new FileOutputStream(certFile)) {
                o.write(cert.getEncoded());
            }
        }
        privateKey = pk;
        certificate = cert;
    }

    @Override
    protected PrivateKey getPrivateKey() {
        return privateKey;
    }

    @Override
    protected Certificate getCertificate() {
        return certificate;
    }

    @Override
    protected String getDeviceName() {
        return "PixelWidget";
    }
}
