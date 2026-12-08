package com.ubtechinc.alpha.hardware;

import java.io.ByteArrayOutputStream;

/**
 * Unit test for the "Sit down" guard in DirectChestController (alpha2-brain#24, #25, #30).
 * A fake port (DirectSerialPort.forTest) records each byte that would go to ttyS1.
 * Pure java.* plus the android.util.Log stub in scripts/test-stubs. No JUnit.
 * Run: scripts/test-apivalidator.py.
 */
public class DirectChestControllerTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void eq(Object want, Object got, String name) {
        // Unbox both sides: an int literal boxed to Integer never equals() a raw int box of the
        // same value across different wrapper types (alpha2-brain#220 test hit this).
        if (want instanceof Number && got instanceof Number) {
            if (longValue((Number) want) != longValue((Number) got)) {
                failed++;
                System.out.println("FAIL " + name + ": want=" + want + " got=" + got);
            } else {
                passed++;
            }
            return;
        }
        if (want == null ? got == null : want.equals(got)) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name + ": want=" + want + " got=" + got);
        }
    }

    private static long longValue(Number n) { return n.longValue(); }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(String.format("%02x", x & 0xFF));
        }
        return sb.toString();
    }

    /** Long-form frame F8 8F LEN 00 00 CMD PAYLOAD CHK ED. */
    private static byte[] frame(int cmd, int... payload) {
        byte[] f = new byte[8 + payload.length];
        f[0] = (byte) 0xF8;
        f[1] = (byte) 0x8F;
        f[2] = (byte) (f.length - 1);
        f[5] = (byte) cmd;
        int sum = (f[2] & 0xFF) + cmd;
        for (int i = 0; i < payload.length; i++) {
            f[6 + i] = (byte) payload[i];
            sum += payload[i];
        }
        f[f.length - 2] = (byte) sum;
        f[f.length - 1] = (byte) 0xED;
        return f;
    }

    private static final class Rig {
        final ByteArrayOutputStream wire = new ByteArrayOutputStream();
        final DirectChestController chest = new DirectChestController(DirectSerialPort.forTest(wire));

        int sent() { return wire.size(); }

        /** True when the wire has a whole frame with this cmd, in the long or short form. */
        boolean hasCmd(int cmd) {
            byte[] b = wire.toByteArray();
            for (int i = 0; i + 5 < b.length; i++) {
                if ((b[i] & 0xFF) == 0xF8 && (b[i + 1] & 0xFF) == 0x8F) {
                    int frameLen = (b[i + 2] & 0xFF) + 1;
                    if (i + frameLen > b.length) continue;
                    if ((b[i + 5] & 0xFF) == cmd || (b[i + 3] & 0xFF) == cmd) return true;
                }
            }
            return false;
        }

        /** The payload of the frame with this cmd (after the cmd byte), or null.
         *  Long form: F8 8F LEN SRC DST CMD PAYLOAD CHK ED (cmd at +5,
         *  LEN = 7 + payload length, payload at +6).
         *  Short form: F8 8F LEN CMD PAYLOAD CHK ED (cmd at +3,
         *  LEN = payload length, payload at +4). */
        byte[] payloadOf(int cmd) {
            byte[] b = wire.toByteArray();
            for (int i = 0; i + 5 < b.length; i++) {
                if ((b[i] & 0xFF) == 0xF8 && (b[i + 1] & 0xFF) == 0x8F) {
                    int frameLen = (b[i + 2] & 0xFF) + 1;
                    if (i + frameLen > b.length) continue;
                    if ((b[i + 5] & 0xFF) == cmd) {
                        return java.util.Arrays.copyOfRange(b, i + 6, i + frameLen - 2);
                    }
                    if ((b[i + 3] & 0xFF) == cmd) {
                        return java.util.Arrays.copyOfRange(b, i + 4, i + frameLen - 2);
                    }
                }
            }
            return null;
        }
    }

    public static void main(String[] args) {
        Rig r = new Rig();
        eq(true, r.chest.isAvailable(), "rig.available");

        // cmd 0x19: on=false is refused without the opt-in, also in the old one-argument form
        eq(false, r.chest.setServoPower(false), "servoPower.off.old");
        eq(false, r.chest.setServoPower(false, false), "servoPower.off");
        eq(0, r.sent(), "servoPower.off.nothingSent");
        eq(true, r.chest.setServoPower(true), "servoPower.on");
        eq(true, r.hasCmd(0x19), "servoPower.on.sent");
        r = new Rig();
        eq(true, r.chest.setServoPower(false, true), "servoPower.off.allowed");
        eq(true, r.hasCmd(0x19), "servoPower.off.allowed.sent");

        // cmd 0x40: enter=true is refused without the opt-in, in each overload
        r = new Rig();
        eq(false, r.chest.setPowerSave(true, true), "powerSave.enter.old2");
        eq(false, r.chest.setPowerSave(true, false, false), "powerSave.enter");
        eq(0, r.sent(), "powerSave.enter.nothingSent");
        eq(true, r.chest.setPowerSave(false, false), "powerSave.leave");
        eq(true, r.chest.setPowerSave(false, true), "powerSave.leave2");
        eq(true, r.hasCmd(0x40), "powerSave.leave.sent");
        r = new Rig();
        eq(true, r.chest.setPowerSave(true, true, true), "powerSave.enter.allowed");
        eq(true, r.hasCmd(0x40), "powerSave.enter.allowed.sent");

        // sendRaw: the frame guard, also in the one-argument form
        byte[] f19off = frame(0x19, 0x00);
        byte[] f40enter = frame(0x40, 0x01, 0x01);
        byte[] fRead = frame(0x06, 0x03);
        r = new Rig();
        eq("f8 8f 08 00 00 19 00 21 ed", hex(f19off), "raw.layout");
        eq(false, r.chest.sendRaw(f19off), "raw.19off.old");
        eq(false, r.chest.sendRaw(f19off, false), "raw.19off");
        eq(false, r.chest.sendRaw(f40enter), "raw.40enter.old");
        eq(false, r.chest.sendRaw(f40enter, false), "raw.40enter");
        byte[] batch = new byte[fRead.length + f19off.length];
        System.arraycopy(fRead, 0, batch, 0, fRead.length);
        System.arraycopy(f19off, 0, batch, fRead.length, f19off.length);
        eq(false, r.chest.sendRaw(batch), "raw.batchSecond");
        // alpha2-brain#25: a split frame, a bad checksum and junk are refused
        eq(false, r.chest.sendRaw(java.util.Arrays.copyOfRange(f19off, 0, 6)), "raw.splitFirst");
        eq(false, r.chest.sendRaw(java.util.Arrays.copyOfRange(f19off, 6, 9)), "raw.splitSecond");
        byte[] bad = f19off.clone();
        bad[bad.length - 2] ^= 0x01;
        eq(false, r.chest.sendRaw(bad), "raw.badChecksum");
        eq(false, r.chest.sendRaw(new byte[]{0x00, 0x01}), "raw.junk");
        eq(false, r.chest.sendRaw(new byte[0]), "raw.empty");
        eq(false, r.chest.sendRaw(null), "raw.null");
        eq(0, r.sent(), "raw.nothingSent");
        // allowed frames go out unchanged
        eq(true, r.chest.sendRaw(fRead), "raw.read");
        eq(hex(fRead), hex(r.wire.toByteArray()), "raw.read.bytes");
        r = new Rig();
        eq(true, r.chest.sendRaw(frame(0x19, 0x01)), "raw.19on");
        eq(true, r.chest.sendRaw(frame(0x40, 0x00, 0x00)), "raw.40leave");
        // the set_uuid frame of ChestQuery: one frame and one 0x00 after it
        byte[] uuid = frame(0x36, 3, 'A', 'B', 'C');
        byte[] uuidPadded = java.util.Arrays.copyOf(uuid, uuid.length + 1);
        eq(true, r.chest.sendRaw(uuidPadded), "raw.setUuidForm");
        r = new Rig();
        eq(true, r.chest.sendRaw(f19off, true), "raw.19off.allowed");
        eq(hex(f19off), hex(r.wire.toByteArray()), "raw.19off.allowed.bytes");

        // alpha2-brain#220: the motor upgrade PAGE frame (cmd 0x11) carries
        // payload byte 1 = 0x01 for a normal page and 0x02 for the last page.
        // The chest starts the servo bus phase only on the 0x02 page.
        // Frame builder = DirectChestController.updateMotorPage; the fake port
        // records the encoded long frame (F8 8F LEN 00 00 11 PAYLOAD CHK ED).
        r = new Rig();
        byte[] data64 = new byte[64];
        for (int i = 0; i < 64; i++) data64[i] = (byte) i;
        eq(true, r.chest.updateMotorPage((byte) 5, 0, data64), "motorPage.normal.sent");
        byte[] p0 = r.payloadOf(0x11);
        eq(68, p0 == null ? -1 : p0.length, "motorPage.normal.payload68");
        eq(5, p0 == null ? -1 : p0[0], "motorPage.normal.id");
        eq(0x01, p0 == null ? -1 : p0[1], "motorPage.normal.flag01");
        eq(0, p0 == null ? -1 : p0[2], "motorPage.normal.seqHi");
        eq(0, p0 == null ? -1 : p0[3], "motorPage.normal.seqLo");
        eq(0, p0 == null ? -1 : p0[4], "motorPage.normal.dataFirst");
        eq(0x3F, p0 == null ? -1 : p0[67], "motorPage.normal.dataLast");
        r = new Rig();
        eq(true, r.chest.updateMotorPage((byte) 5, 111, data64, true), "motorPage.last.sent");
        byte[] pLast = r.payloadOf(0x11);
        eq(68, pLast == null ? -1 : pLast.length, "motorPage.last.payload68");
        eq(0x02, pLast == null ? -1 : pLast[1], "motorPage.last.flag02");
        eq(0x00, pLast == null ? -1 : pLast[2], "motorPage.last.seqHi");
        eq(0x6F, pLast == null ? -1 : pLast[3], "motorPage.last.seqLo");
        // the 64-byte payload is intact on the last page too
        eq(0x3F, pLast == null ? -1 : pLast[67], "motorPage.last.dataLast");
        r = new Rig();
        eq(true, r.chest.updateMotorPage((byte) 5, 111, data64, true), "motorPage.last4.sent");
        byte[] p4 = r.payloadOf(0x11);
        eq(0x02, p4 == null ? -1 : p4[1], "motorPage.last4.flag02");
        r = new Rig();
        eq(false, r.chest.updateMotorPage((byte) 0, 0, data64, false), "motorPage.badId");
        eq(0, r.sent(), "motorPage.badId.nothingSent");

        System.out.println("DirectChestControllerTest: passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
