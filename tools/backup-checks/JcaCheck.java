import java.nio.ByteBuffer;
import java.nio.file.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/**
 * Decrypts the fixture made by the Python reference using exactly the JCA calls AvxCrypto.kt makes
 * (PBKDF2WithHmacSHA256, AES/GCM/NoPadding, header as AAD). Run: java JcaCheck.java <fixtures dir>
 */
public class JcaCheck {
    static byte[] decrypt(byte[] blob, char[] pw) throws Exception {
        ByteBuffer b = ByteBuffer.wrap(blob);
        b.position(4);
        int version = b.get(), kdf = b.get(), iters = b.getInt();
        int sl = b.get() & 0xFF; byte[] salt = new byte[sl]; b.get(salt);
        int nl = b.get() & 0xFF; byte[] nonce = new byte[nl]; b.get(nonce);
        int hl = b.position();
        PBEKeySpec spec = new PBEKeySpec(pw, salt, iters, 256);
        SecretKeySpec key = new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        c.updateAAD(blob, 0, hl);
        return c.doFinal(blob, hl, blob.length - hl);
    }
    public static void main(String[] a) throws Exception {
        Path dir = Paths.get(a[0]);
        byte[] enc = Files.readAllBytes(dir.resolve("valid_encrypted.avx"));
        byte[] plain = Files.readAllBytes(dir.resolve("valid_plain.avx"));
        byte[] out = decrypt(enc, "correct horse battery".toCharArray());
        System.out.println("PASS  Java JCA decrypts the Python-made envelope and matches the plain package: " + java.util.Arrays.equals(out, plain));
        if (!java.util.Arrays.equals(out, plain)) System.exit(1);
        try { decrypt(enc, "wrong password".toCharArray()); System.out.println("FAIL  wrong password accepted"); System.exit(1); }
        catch (AEADBadTagException e) { System.out.println("PASS  Java JCA rejects a wrong password with AEADBadTagException (the exception AvxCrypto.kt maps to WRONG_PASSWORD)"); }
    }
}
