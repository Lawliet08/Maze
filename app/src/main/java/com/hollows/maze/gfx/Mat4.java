package com.hollows.maze.gfx;

/** Column-major 4x4 matrix helpers on plain float arrays (GL layout: m[col * 4 + row]). */
public final class Mat4 {
    private Mat4() {
    }

    private static final float[] TMP = new float[16];

    public static void identity(float[] m, int o) {
        for (int i = 0; i < 16; i++) m[o + i] = 0f;
        m[o] = m[o + 5] = m[o + 10] = m[o + 15] = 1f;
    }

    /** r = a * b. r must not alias a or b. */
    public static void mul(float[] r, int ro, float[] a, int ao, float[] b, int bo) {
        for (int c = 0; c < 4; c++) {
            float b0 = b[bo + c * 4], b1 = b[bo + c * 4 + 1], b2 = b[bo + c * 4 + 2], b3 = b[bo + c * 4 + 3];
            r[ro + c * 4] = a[ao] * b0 + a[ao + 4] * b1 + a[ao + 8] * b2 + a[ao + 12] * b3;
            r[ro + c * 4 + 1] = a[ao + 1] * b0 + a[ao + 5] * b1 + a[ao + 9] * b2 + a[ao + 13] * b3;
            r[ro + c * 4 + 2] = a[ao + 2] * b0 + a[ao + 6] * b1 + a[ao + 10] * b2 + a[ao + 14] * b3;
            r[ro + c * 4 + 3] = a[ao + 3] * b0 + a[ao + 7] * b1 + a[ao + 11] * b2 + a[ao + 15] * b3;
        }
    }

    /** m = m * b (in place). Not thread safe. */
    public static synchronized void mulInPlace(float[] m, int mo, float[] b, int bo) {
        mul(TMP, 0, m, mo, b, bo);
        System.arraycopy(TMP, 0, m, mo, 16);
    }

    public static void perspective(float[] m, float fovyDeg, float aspect, float near, float far) {
        float f = (float) (1.0 / Math.tan(Math.toRadians(fovyDeg) * 0.5));
        for (int i = 0; i < 16; i++) m[i] = 0f;
        m[0] = f / aspect;
        m[5] = f;
        m[10] = (far + near) / (near - far);
        m[11] = -1f;
        m[14] = 2f * far * near / (near - far);
    }

    /** View matrix looking from eye along forward (need not be normalised) with the given up hint. */
    public static void lookDir(float[] m, float ex, float ey, float ez, float fx, float fy, float fz,
                               float ux, float uy, float uz) {
        float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx /= fl;
        fy /= fl;
        fz /= fl;
        // right = f x up
        float rx = fy * uz - fz * uy, ry = fz * ux - fx * uz, rz = fx * uy - fy * ux;
        float rl = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        rx /= rl;
        ry /= rl;
        rz /= rl;
        // true up = r x f
        float vx = ry * fz - rz * fy, vy = rz * fx - rx * fz, vz = rx * fy - ry * fx;
        m[0] = rx; m[4] = ry; m[8] = rz; m[12] = -(rx * ex + ry * ey + rz * ez);
        m[1] = vx; m[5] = vy; m[9] = vz; m[13] = -(vx * ex + vy * ey + vz * ez);
        m[2] = -fx; m[6] = -fy; m[10] = -fz; m[14] = fx * ex + fy * ey + fz * ez;
        m[3] = 0; m[7] = 0; m[11] = 0; m[15] = 1;
    }

    public static void translation(float[] m, int o, float x, float y, float z) {
        identity(m, o);
        m[o + 12] = x;
        m[o + 13] = y;
        m[o + 14] = z;
    }

    /** Rotation from Euler angles applied as Ry * Rx * Rz (yaw, then pitch, then roll in local space). */
    public static void rotationYXZ(float[] m, int o, float yaw, float pitch, float roll) {
        float cy = (float) Math.cos(yaw), sy = (float) Math.sin(yaw);
        float cx = (float) Math.cos(pitch), sx = (float) Math.sin(pitch);
        float cz = (float) Math.cos(roll), sz = (float) Math.sin(roll);
        // R = Ry * Rx * Rz
        m[o] = cy * cz + sy * sx * sz;
        m[o + 1] = cx * sz;
        m[o + 2] = -sy * cz + cy * sx * sz;
        m[o + 3] = 0;
        m[o + 4] = -cy * sz + sy * sx * cz;
        m[o + 5] = cx * cz;
        m[o + 6] = sy * sz + cy * sx * cz;
        m[o + 7] = 0;
        m[o + 8] = sy * cx;
        m[o + 9] = -sx;
        m[o + 10] = cy * cx;
        m[o + 11] = 0;
        m[o + 12] = 0;
        m[o + 13] = 0;
        m[o + 14] = 0;
        m[o + 15] = 1;
    }

    public static boolean invert(float[] inv, float[] m) {
        float a00 = m[0], a01 = m[1], a02 = m[2], a03 = m[3];
        float a10 = m[4], a11 = m[5], a12 = m[6], a13 = m[7];
        float a20 = m[8], a21 = m[9], a22 = m[10], a23 = m[11];
        float a30 = m[12], a31 = m[13], a32 = m[14], a33 = m[15];
        float b00 = a00 * a11 - a01 * a10, b01 = a00 * a12 - a02 * a10, b02 = a00 * a13 - a03 * a10;
        float b03 = a01 * a12 - a02 * a11, b04 = a01 * a13 - a03 * a11, b05 = a02 * a13 - a03 * a12;
        float b06 = a20 * a31 - a21 * a30, b07 = a20 * a32 - a22 * a30, b08 = a20 * a33 - a23 * a30;
        float b09 = a21 * a32 - a22 * a31, b10 = a21 * a33 - a23 * a31, b11 = a22 * a33 - a23 * a32;
        float det = b00 * b11 - b01 * b10 + b02 * b09 + b03 * b08 - b04 * b07 + b05 * b06;
        if (Math.abs(det) < 1e-12f) return false;
        det = 1f / det;
        inv[0] = (a11 * b11 - a12 * b10 + a13 * b09) * det;
        inv[1] = (a02 * b10 - a01 * b11 - a03 * b09) * det;
        inv[2] = (a31 * b05 - a32 * b04 + a33 * b03) * det;
        inv[3] = (a22 * b04 - a21 * b05 - a23 * b03) * det;
        inv[4] = (a12 * b08 - a10 * b11 - a13 * b07) * det;
        inv[5] = (a00 * b11 - a02 * b08 + a03 * b07) * det;
        inv[6] = (a32 * b02 - a30 * b05 - a33 * b01) * det;
        inv[7] = (a20 * b05 - a22 * b02 + a23 * b01) * det;
        inv[8] = (a10 * b10 - a11 * b08 + a13 * b06) * det;
        inv[9] = (a01 * b08 - a00 * b10 - a03 * b06) * det;
        inv[10] = (a30 * b04 - a31 * b02 + a33 * b00) * det;
        inv[11] = (a21 * b02 - a20 * b04 - a23 * b00) * det;
        inv[12] = (a11 * b07 - a10 * b09 - a12 * b06) * det;
        inv[13] = (a00 * b09 - a01 * b07 + a02 * b06) * det;
        inv[14] = (a31 * b01 - a30 * b03 - a32 * b00) * det;
        inv[15] = (a20 * b03 - a21 * b01 + a22 * b00) * det;
        return true;
    }
}
