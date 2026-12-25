/*
 * SPDX-License-Identifier: CC-BY-NC-SA-4.0
 * Derived from fifthBro/mh2p-cluster; licensed under CC BY-NC-SA 4.0
 * (https://creativecommons.org/licenses/by-nc-sa/4.0/).
 * a78c7/touareg-cn-carplay-mods v25.2 src/cl_render/navbox.c
 * https://github.com/a78c7/touareg-cn-carplay-mods/blob/v25.2/src/cl_render/navbox.c
 * Touareg+ HUD adaptation. Keep a real zero angle, omit unknown exits.
 */
static inline float nav_fabsf(float x)  { return x < 0.0f ? -x : x; }

static float nav_sqrtf(float x) {
    if (x <= 0.0f) return 0.0f;
    union { float f; uint32_t u; } v;
    v.f = x;
    v.u = (v.u >> 1) + 0x1fc00000U;
    float g = v.f;
    for (int i = 0; i < 4; i++) g = 0.5f * (g + x / g);
    return g;
}

static float nav_sinf(float x) {
    const float PI = 3.14159265f, TWO_PI = 6.28318531f;
    while (x > PI)  x -= TWO_PI;
    while (x < -PI) x += TWO_PI;
    if (x > PI * 0.5f)  x = PI - x;
    if (x < -PI * 0.5f) x = -PI - x;
    float x2 = x * x;
    return x * (1.0f - x2 * (0.16666667f - x2 * (0.00833333f - x2 * 0.00019841f)));
}

static float nav_cosf(float x) {
    return nav_sinf(x + 1.57079633f);
}

static float nav_atan2f(float y, float x) {
    const float PI = 3.14159265f, HALF_PI = 1.57079633f;
    if (x == 0.0f) return y > 0.0f ? HALF_PI : (y < 0.0f ? -HALF_PI : 0.0f);
    float ax = nav_fabsf(x), ay = nav_fabsf(y);
    float z, r;
    if (ax >= ay) {
        z = ay / ax;
        r = z / (1.0f + 0.28125f * z * z);
    } else {
        z = ax / ay;
        r = HALF_PI - z / (1.0f + 0.28125f * z * z);
    }
    if (x < 0.0f) r = PI - r;
    return y < 0.0f ? -r : r;
}
/* ---- 基础像素混合（与 dash.c 一致：0xAARRGGBB 直通 Alpha） ---- */
static inline uint32_t nav_px(int r, int g, int b, int a) {
    return ((uint32_t)a << 24) | ((uint32_t)r << 16) | ((uint32_t)g << 8) | (uint32_t)b;
}

static inline void nav_blend_px(int x, int y, int r, int g, int b, int cov) {
    if (cov <= 0 || x < 0 || x >= g_nav_w || y < 0 || y >= g_nav_h) return;
    if (cov > 255) cov = 255;
    uint32_t d = g_nav_px[y * g_nav_w + x];
    int da = (int)(d >> 24);
    int dr = (int)((d >> 16) & 255);
    int dg = (int)((d >> 8) & 255);
    int db = (int)(d & 255);
    int inv = 255 - cov;
    int nr = (dr * inv + r * cov + 127) / 255;
    int ng = (dg * inv + g * cov + 127) / 255;
    int nb = (db * inv + b * cov + 127) / 255;
    int na = da + ((255 - da) * cov + 127) / 255;
    g_nav_px[y * g_nav_w + x] = nav_px(nr, ng, nb, na);
}
/* ---- 抗锯齿 SDF 矢量图标渲染引擎（零重叠接缝） ---- */
static float nav_sdf_seg(float px, float py, float ax, float ay, float bx, float by) {
    float pax = px - ax, pay = py - ay;
    float bax = bx - ax, bay = by - ay;
    float d2 = bax * bax + bay * bay;
    float h = d2 > 1e-6f ? (pax * bax + pay * bay) / d2 : 0.0f;
    if (h < 0.0f) h = 0.0f;
    if (h > 1.0f) h = 1.0f;
    float dx = pax - bax * h, dy = pay - bay * h;
    return nav_sqrtf(dx * dx + dy * dy);
}

/* 三角形有符号距离（内部为负，外部为正） */
static float nav_sdf_tri(float px, float py, float x0, float y0, float x1, float y1, float x2, float y2) {
    float e0x = x1 - x0, e0y = y1 - y0;
    float e1x = x2 - x1, e1y = y2 - y1;
    float e2x = x0 - x2, e2y = y0 - y2;
    float v0x = px - x0, v0y = py - y0;
    float v1x = px - x1, v1y = py - y1;
    float v2x = px - x2, v2y = py - y2;
    float d0 = nav_sdf_seg(px, py, x0, y0, x1, y1);
    float d1 = nav_sdf_seg(px, py, x1, y1, x2, y2);
    float d2 = nav_sdf_seg(px, py, x2, y2, x0, y0);
    float d = d0 < d1 ? d0 : d1;
    if (d2 < d) d = d2;
    float c0 = e0x * v0y - e0y * v0x;
    float c1 = e1x * v1y - e1y * v1x;
    float c2 = e2x * v2y - e2y * v2x;
    int inside = (c0 >= 0 && c1 >= 0 && c2 >= 0) || (c0 <= 0 && c1 <= 0 && c2 <= 0);
    return inside ? -d : d;
}

/* 圆弧到点的距离（角度为标准弧度，screen 坐标系 +x 右、+y 下；a0 -> a1 按 ccw_screen=+1/-1 走） */
static float nav_sdf_arc(float px, float py, float cx, float cy, float R, float a0, float a1) {
    /* 假设 a0 <= a1（按递增弧度扫描，总跨度 <= 2*PI） */
    float dx = px - cx, dy = py - cy;
    float ang = nav_atan2f(dy, dx);
    float two_pi = 6.2831853f;
    while (ang < a0) ang += two_pi;
    while (ang > a0 + two_pi) ang -= two_pi;
    if (ang <= a1) {
        return nav_fabsf(nav_sqrtf(dx * dx + dy * dy) - R);
    }
    float ax0 = cx + R * nav_cosf(a0), ay0 = cy + R * nav_sinf(a0);
    float ax1 = cx + R * nav_cosf(a1), ay1 = cy + R * nav_sinf(a1);
    float dx0 = px - ax0, dy0 = py - ay0;
    float dx1 = px - ax1, dy1 = py - ay1;
    float d0 = nav_sqrtf(dx0 * dx0 + dy0 * dy0);
    float d1 = nav_sqrtf(dx1 * dx1 + dy1 * dy1);
    return d0 < d1 ? d0 : d1;
}

typedef struct {
    int   type;   /* 0=capsule(x0,y0,x1,y1,r), 1=tri(x0,y0,x1,y1,x2,y2), 2=arc(cx,cy,R,a0,a1,r), 3=circle(cx,cy,r) */
    int   layer;  /* 0=暗淡底图, 1=前景高亮 */
    float p[6];
} nav_prim_t;

#define NAV_MAX_PRIMS 32
typedef struct {
    nav_prim_t list[NAV_MAX_PRIMS];
    int        n;
} nav_shape_t;

static void nav_sh_cap(nav_shape_t *sh, int layer, float x0, float y0, float x1, float y1, float r) {
    if (sh->n >= NAV_MAX_PRIMS) return;
    nav_prim_t *q = &sh->list[sh->n++];
    q->type = 0; q->layer = layer;
    q->p[0] = x0; q->p[1] = y0; q->p[2] = x1; q->p[3] = y1; q->p[4] = r;
}

static void nav_sh_tri(nav_shape_t *sh, int layer, float x0, float y0, float x1, float y1, float x2, float y2) {
    if (sh->n >= NAV_MAX_PRIMS) return;
    nav_prim_t *q = &sh->list[sh->n++];
    q->type = 1; q->layer = layer;
    q->p[0] = x0; q->p[1] = y0; q->p[2] = x1; q->p[3] = y1; q->p[4] = x2; q->p[5] = y2;
}

static void nav_sh_arc(nav_shape_t *sh, int layer, float cx, float cy, float R, float a0, float a1, float r) {
    if (sh->n >= NAV_MAX_PRIMS) return;
    nav_prim_t *q = &sh->list[sh->n++];
    q->type = 2; q->layer = layer;
    q->p[0] = cx; q->p[1] = cy; q->p[2] = R; q->p[3] = a0; q->p[4] = a1; q->p[5] = r;
}

/* 在 (tx,ty) 处沿单位方向 (dx,dy) 添加三角形箭头 */
static void nav_sh_head(nav_shape_t *sh, int layer, float tx, float ty, float dx, float dy, float len, float hw) {
    float l = nav_sqrtf(dx * dx + dy * dy);
    if (l < 1e-5f) return;
    dx /= l; dy /= l;
    float bx = tx - dx * len, by = ty - dy * len;
    float nx = -dy, ny = dx;
    nav_sh_tri(sh, layer, tx, ty, bx + nx * hw, by + ny * hw, bx - nx * hw, by - ny * hw);
}

/* 将形状组在局部坐标 [0..size]×[0..size] 栅格化到 (ox, oy) 处 */
static void nav_sh_render(const nav_shape_t *sh, int ox, int oy, int w, int h,
                          int dr, int dg, int db, int da,
                          int fr, int fg, int fb, int fa) {
    for (int y = 0; y < h; y++) {
        int py = oy + y;
        if (py < 0 || py >= g_nav_h) continue;
        float fy = (float)y + 0.5f;
        for (int x = 0; x < w; x++) {
            int px = ox + x;
            if (px < 0 || px >= g_nav_w) continue;
            float fx = (float)x + 0.5f;
            float dmin[2] = { 1e9f, 1e9f };
            for (int i = 0; i < sh->n; i++) {
                const nav_prim_t *q = &sh->list[i];
                float d = 1e9f;
                if (q->type == 0) {
                    d = nav_sdf_seg(fx, fy, q->p[0], q->p[1], q->p[2], q->p[3]) - q->p[4];
                } else if (q->type == 1) {
                    d = nav_sdf_tri(fx, fy, q->p[0], q->p[1], q->p[2], q->p[3], q->p[4], q->p[5]);
                } else if (q->type == 2) {
                    d = nav_sdf_arc(fx, fy, q->p[0], q->p[1], q->p[2], q->p[3], q->p[4]) - q->p[5];
                } else if (q->type == 3) {
                    float dcx = fx - q->p[0], dcy = fy - q->p[1];
                    d = nav_sqrtf(dcx * dcx + dcy * dcy) - q->p[2];
                }
                if (d < dmin[q->layer]) dmin[q->layer] = d;
            }
            if (dmin[0] < 0.7f && da > 0) {
                float cov = 0.55f - dmin[0];
                if (cov > 1.0f) cov = 1.0f;
                if (cov > 0.0f) nav_blend_px(px, py, dr, dg, db, (int)(da * cov + 0.5f));
            }
            if (dmin[1] < 0.7f && fa > 0) {
                float cov = 0.55f - dmin[1];
                if (cov > 1.0f) cov = 1.0f;
                if (cov > 0.0f) nav_blend_px(px, py, fr, fg, fb, (int)(fa * cov + 0.5f));
            }
        }
    }
}

/* ---- 转向图标生成（覆盖全部 iAP2 ManeuverType 0..53） ---- */
static void nav_build_turn_icon(nav_shape_t *sh, int S, int mtype, int junction, int exit_angle, int driving_side, int *rb_exit_num) {
    sh->n = 0;
    *rb_exit_num = 0;
    float s = (float)S / 64.0f;
    float st = 4.6f * s;     /* 主干半径（线宽 ~9.2px @ 64px） */
    float dst = 3.6f * s;    /* 暗淡辅线半径 */
    float ah_l = 16.0f * s;  /* 箭头长度 */
    float ah_w = 11.5f * s;  /* 箭头半宽 */
    const float PI = 3.14159265f;

    /* 环岛判断 */
    int is_rb = (junction == 1) || mtype == 6 || mtype == 7 || mtype == 19 || (mtype >= 28 && mtype <= 46);
    if (is_rb) {
        if (mtype >= 28 && mtype <= 46) *rb_exit_num = mtype - 27;
        float cx = 32.0f * s, cy = 31.0f * s, R = 14.0f * s;
        /* 暗淡完整环岛圆环 + 底部入口 */
        nav_sh_arc(sh, 0, cx, cy, R, 0.0f, 6.283185f, 3.2f * s);
        /* 出口角度：iAP2 0=直行(正上 -PI/2), +90=右(0), -90=左(-PI), ±180=掉头(+PI/2) */
        float ex_deg = (float)exit_angle;
        if (mtype == 19 || exit_angle==180 || exit_angle==-180) {
            float x1=cx+(driving_side?-8.f:8.f)*s, x2=2*cx-x1;
            nav_sh_arc(sh,1,cx,cy,R,-PI,PI,3.6f*s);
            nav_sh_cap(sh,1,x1,60*s,x1,cy+R-2*s,3*s);
            nav_sh_cap(sh,1,x2,cy+R-2*s,x2,53*s,2.7f*s);
            nav_sh_head(sh,1,x2,64*s,0,1,11*s,7*s);
            return;
        }
        else if (exit_angle == 1000) {
            /* Only the circle and the known exit number are reliable. */
            return;
        }
        /* Keep the arrowhead clear of the stem on near-return exits.
         * Only the drawing is spaced. Junction matching uses the raw angle. */
        if(ex_deg>144.f)ex_deg=144.f;
        if(ex_deg< -144.f)ex_deg=-144.f;
        float ex_ang = (-90.0f + ex_deg) * (PI / 180.0f);
        /* 入口位于正下方 +PI/2；右行逆时针绕行（屏幕坐标角度递减），左行顺时针（角度递增） */
        float ent = PI * 0.5f;
        if (!driving_side) {
            float a1 = ent, a0 = ex_ang;
            while (a0 >= a1) a0 -= 2.0f * PI;
            if (a1 - a0 < 0.35f) a0 = a1 - 0.8f;
            nav_sh_arc(sh, 1, cx, cy, R, a0, a1, 3.8f * s);
        } else {
            float a0 = ent, a1 = ex_ang;
            while (a1 <= a0) a1 += 2.0f * PI;
            if (a1 - a0 < 0.35f) a1 = a0 + 0.8f;
            nav_sh_arc(sh, 1, cx, cy, R, a0, a1, 3.8f * s);
        }
        nav_sh_cap(sh, 1, cx, 60.0f * s, cx, cy + R, 3.8f * s);
        float dx = nav_cosf(ex_ang), dy = nav_sinf(ex_ang);
        float sx0 = cx + dx * R, sy0 = cy + dy * R;
        float tx = cx + dx * (R + 17.0f * s), ty = cy + dy * (R + 17.0f * s);
        nav_sh_cap(sh, 1, sx0, sy0, cx + dx * (R + 6.0f * s), cy + dy * (R + 6.0f * s), 3.6f * s);
        nav_sh_head(sh, 1, tx, ty, dx, dy, 10.0f * s, 7.2f * s);
        return;
    }

    /* 到达目的地 */
    if (mtype == 10 || mtype == 12 || mtype == 24 || mtype == 25 || mtype == 27) {
        float cx = 32.0f * s, cy = 24.0f * s;
        /* 水滴/定位大头针 */
        nav_sh_arc(sh,1,cx,cy,10.0f*s,0,2*PI,4.0f*s);
        nav_sh_tri(sh, 1, cx - 12.0f * s, cy + 7.0f * s, cx + 12.0f * s, cy + 7.0f * s, cx, 53.0f * s);
        if(mtype==24 || mtype==25){
            float sign=mtype==24?-1.f:1.f;
            nav_sh_head(sh,1,cx+sign*31*s,cy,sign,0,11*s,8*s);
        }
        nav_sh_cap(sh, 0, 18.0f * s, 57.0f * s, 46.0f * s, 57.0f * s, 2.2f * s);
        return;
    }

    switch (mtype) {
    case 15:case 16:case 17: /* Ferry. Direction in the caption. */
        nav_sh_cap(sh,1,32*s,9*s,32*s,20*s,3*s);
        nav_sh_cap(sh,1,19*s,20*s,45*s,20*s,3*s);
        nav_sh_cap(sh,1,19*s,20*s,19*s,30*s,3*s);
        nav_sh_cap(sh,1,45*s,20*s,45*s,30*s,3*s);
        nav_sh_tri(sh,1,7*s,35*s,32*s,24*s,57*s,35*s);
        nav_sh_tri(sh,1,7*s,35*s,57*s,35*s,32*s,54*s);
        for(int j=0;j<4;j++){
            nav_sh_cap(sh,0,(8+12*j)*s,56*s,(14+12*j)*s,52*s,2*s);
            nav_sh_cap(sh,0,(14+12*j)*s,52*s,(20+12*j)*s,56*s,2*s);
        }
        break;
    case 51: /* Highway change with no specified side. */
        for(int j=-1;j<=1;j+=2){
            nav_sh_cap(sh,1,(32+10*j)*s,9*s,(32+19*j)*s,56*s,3*s);
            nav_sh_cap(sh,1,(32+16*j)*s,9*s,(32+25*j)*s,56*s,1.5f*s);
        }
        nav_sh_cap(sh,1,7*s,29*s,57*s,29*s,3*s);
        break;
    case 1:  /* 左转 */
    case 20: /* 尽头左转 */
        if (mtype == 1) nav_sh_cap(sh, 0, 42.0f * s, 26.0f * s, 42.0f * s, 10.0f * s, dst);
        nav_sh_cap(sh, 1, 42.0f * s, 56.0f * s, 42.0f * s, 32.0f * s, st);
        nav_sh_arc(sh, 1, 32.0f * s, 32.0f * s, 10.0f * s, -PI * 0.5f, 0.0f, st);
        nav_sh_cap(sh, 1, 32.0f * s, 22.0f * s, 20.0f * s, 22.0f * s, st);
        nav_sh_head(sh, 1, 7.0f * s, 22.0f * s, -1.0f, 0.0f, ah_l, ah_w);
        break;

    case 2:  /* 右转 */
    case 21: /* 尽头右转 */
        if (mtype == 2) nav_sh_cap(sh, 0, 22.0f * s, 26.0f * s, 22.0f * s, 10.0f * s, dst);
        nav_sh_cap(sh, 1, 22.0f * s, 56.0f * s, 22.0f * s, 32.0f * s, st);
        nav_sh_arc(sh, 1, 32.0f * s, 32.0f * s, 10.0f * s, -PI, -PI * 0.5f, st);
        nav_sh_cap(sh, 1, 32.0f * s, 22.0f * s, 44.0f * s, 22.0f * s, st);
        nav_sh_head(sh, 1, 57.0f * s, 22.0f * s, 1.0f, 0.0f, ah_l, ah_w);
        break;

    case 13: /* 靠左 */
    case 49: /* 向左前方 */
    case 52: /* 左侧并入/切换高速 */
    case 22: /* 高速左侧出口 */
        nav_sh_cap(sh, 0, 38.0f * s, 56.0f * s, 38.0f * s, 14.0f * s, dst);
        nav_sh_head(sh, 0, 38.0f * s, 8.0f * s, 0.0f, -1.0f, 11.0f * s, 7.5f * s);
        nav_sh_cap(sh, 1, 38.0f * s, 56.0f * s, 38.0f * s, 36.0f * s, st);
        nav_sh_cap(sh, 1, 38.0f * s, 36.0f * s, 21.0f * s, 19.0f * s, st);
        nav_sh_head(sh, 1, 12.0f * s, 10.0f * s, -0.707f, -0.707f, ah_l, ah_w);
        break;

    case 14: /* 靠右 */
    case 50: /* 向右前方 */
    case 53: /* 右侧并入/切换高速 */
    case 8:  /* 高速出口（默认右侧，左行国家左侧） */
    case 23: /* 高速右侧出口 */
        if (mtype == 8 && driving_side == 1) {
            nav_sh_cap(sh, 0, 38.0f * s, 56.0f * s, 38.0f * s, 14.0f * s, dst);
            nav_sh_cap(sh, 1, 38.0f * s, 56.0f * s, 38.0f * s, 36.0f * s, st);
            nav_sh_cap(sh, 1, 38.0f * s, 36.0f * s, 21.0f * s, 19.0f * s, st);
            nav_sh_head(sh, 1, 12.0f * s, 10.0f * s, -0.707f, -0.707f, ah_l, ah_w);
        } else {
            nav_sh_cap(sh, 0, 26.0f * s, 56.0f * s, 26.0f * s, 14.0f * s, dst);
            nav_sh_head(sh, 0, 26.0f * s, 8.0f * s, 0.0f, -1.0f, 11.0f * s, 7.5f * s);
            nav_sh_cap(sh, 1, 26.0f * s, 56.0f * s, 26.0f * s, 36.0f * s, st);
            nav_sh_cap(sh, 1, 26.0f * s, 36.0f * s, 43.0f * s, 19.0f * s, st);
            nav_sh_head(sh, 1, 52.0f * s, 10.0f * s, 0.707f, -0.707f, ah_l, ah_w);
        }
        break;

    case 9:  /* 上匝道并入主路 */
        nav_sh_cap(sh, 0, 22.0f * s, 56.0f * s, 22.0f * s, 24.0f * s, dst);
        nav_sh_cap(sh, 1, 44.0f * s, 56.0f * s, 28.0f * s, 32.0f * s, st);
        nav_sh_cap(sh, 1, 28.0f * s, 32.0f * s, 28.0f * s, 20.0f * s, st);
        nav_sh_head(sh, 1, 28.0f * s, 7.0f * s, 0.0f, -1.0f, ah_l, ah_w);
        break;

    case 47: /* 向左后方急转 */
        nav_sh_cap(sh, 0, 44.0f * s, 24.0f * s, 44.0f * s, 10.0f * s, dst);
        nav_sh_cap(sh, 1, 44.0f * s, 56.0f * s, 44.0f * s, 24.0f * s, st);
        nav_sh_cap(sh, 1, 44.0f * s, 24.0f * s, 21.0f * s, 42.0f * s, st);
        nav_sh_head(sh, 1, 11.0f * s, 50.0f * s, -0.78f, 0.62f, ah_l, ah_w);
        break;

    case 48: /* 向右后方急转 */
        nav_sh_cap(sh, 0, 20.0f * s, 24.0f * s, 20.0f * s, 10.0f * s, dst);
        nav_sh_cap(sh, 1, 20.0f * s, 56.0f * s, 20.0f * s, 24.0f * s, st);
        nav_sh_cap(sh, 1, 20.0f * s, 24.0f * s, 43.0f * s, 42.0f * s, st);
        nav_sh_head(sh, 1, 53.0f * s, 50.0f * s, 0.78f, 0.62f, ah_l, ah_w);
        break;

    case 4:  /* 掉头 */
    case 18:
    case 26:
        if (!driving_side) {
            nav_sh_cap(sh, 1, 44.0f * s, 56.0f * s, 44.0f * s, 24.0f * s, st);
            nav_sh_arc(sh, 1, 32.0f * s, 24.0f * s, 12.0f * s, -PI, 0.0f, st);
            nav_sh_cap(sh, 1, 20.0f * s, 24.0f * s, 20.0f * s, 39.0f * s, st);
            nav_sh_head(sh, 1, 20.0f * s, 53.0f * s, 0.0f, 1.0f, ah_l, ah_w);
        } else {
            nav_sh_cap(sh, 1, 20.0f * s, 56.0f * s, 20.0f * s, 24.0f * s, st);
            nav_sh_arc(sh, 1, 32.0f * s, 24.0f * s, 12.0f * s, -PI, 0.0f, st);
            nav_sh_cap(sh, 1, 44.0f * s, 24.0f * s, 44.0f * s, 39.0f * s, st);
            nav_sh_head(sh, 1, 44.0f * s, 53.0f * s, 0.0f, 1.0f, ah_l, ah_w);
        }
        break;

    default: /* 直行 / 沿道路继续行驶 */
        nav_sh_cap(sh, 1, 32.0f * s, 56.0f * s, 32.0f * s, 20.0f * s, st);
        nav_sh_head(sh, 1, 32.0f * s, 7.0f * s, 0.0f, -1.0f, ah_l, ah_w);
        break;
    }
}
/* ---- 车道指引（0x5204）单条车道矢量箭头 ---- */
static int nav_snap_lane_bucket(int deg) {
    /* 返回 0:直行, 1:左前(-45), 2:左(-90), 3:左急(-135), 4:左掉头(-180),
     *      5:右前(+45), 6:右(+90), 7:右急(+135), 8:右掉头(+180) */
    while (deg > 180) deg -= 360;
    while (deg < -180) deg += 360;
    if (deg >= -22 && deg <= 22)   return 0;
    if (deg >= -67 && deg < -22)   return 1;
    if (deg >= -112 && deg < -67)  return 2;
    if (deg >= -157 && deg < -112) return 3;
    if (deg < -157)                return 4;
    if (deg > 22 && deg <= 67)     return 5;
    if (deg > 67 && deg <= 112)    return 6;
    if (deg > 112 && deg <= 157)   return 7;
    return 8;
}

/* Pixel-sized lane glyphs. A single bend uses the full cell width.
 * For a split, stagger the arrowheads vertically to leave a black gap. */
static void nav_lane_symbol(nav_shape_t *sh,int layer,int bucket,int mask,float w,float h){
    const float pi=3.14159265f;
    int left=mask&30, right=mask&480, split=(mask&(mask-1))!=0;
    float scale=w/19.f;
    if(scale>1.48f)scale=1.48f;
    float st=1.58f*scale, base=h-3, top=2;
    float cx=w*.5f;
    if(!right && left)cx+=w*(split?.135f:.23f);
    if(!left && right)cx-=w*(split?.135f:.23f);
    int sign=bucket<5?-1:1;
    float tip=sign<0?1.35f:w-1.35f;
    float span=(tip-cx)*sign;
    if(!bucket){
        float len=(split?6.4f:7.5f)*scale,half=(split?4.05f:5.25f)*scale;
        nav_sh_cap(sh,layer,cx,base,cx,top+len-st*.55f,st);
        nav_sh_head(sh,layer,cx,top,0,-1,len,half);
        return;
    }
    if(bucket==4 || bucket==8){
        float r=w*.21f, mid=w*.5f-sign*w*.04f, y=top+r+st;
        float end=mid+sign*r,stem=mid-sign*r;
        nav_sh_cap(sh,layer,stem,base,stem,y,st);
        nav_sh_arc(sh,layer,mid,y,r,-pi,0,st);
        nav_sh_cap(sh,layer,end,y,end,y+6*scale,st);
        nav_sh_head(sh,layer,end,y+11.4f*scale,0,1,6.5f*scale,3.75f*scale);
        return;
    }
    float len=(split?5.1f:6.5f)*scale, half=(split?3.75f:4.5f)*scale;
    if(bucket==1 || bucket==5){
        float y=top+(split?7.6f:1.8f)*scale;
        float bend=y+span;
        if(bend>base-4)bend=base-4;
        nav_sh_cap(sh,layer,cx,base,cx,bend,st);
        float dx=tip-cx,dy=y-bend;
        float k=(len-st*.7f)/nav_sqrtf(dx*dx+dy*dy);
        nav_sh_cap(sh,layer,cx,bend,tip-k*dx,y-k*dy,st);
        nav_sh_head(sh,layer,tip,y,dx,dy,len,half);
    }else if(bucket==2 || bucket==6){
        float y=top+(split?13.f:7.f)*scale;
        nav_sh_cap(sh,layer,cx,base,cx,y,st);
        nav_sh_cap(sh,layer,cx,y,tip-sign*(len-st*.6f),y,st);
        nav_sh_head(sh,layer,tip,y,sign,0,len,half);
    }else{
        float y=top+(split?11.f:3.5f)*scale;
        nav_sh_cap(sh,layer,cx,base,cx,y,st);
        float run=span-(len-st*.6f)*.707f;
        nav_sh_cap(sh,layer,cx,y,cx+sign*run,y+run,st);
        nav_sh_head(sh,layer,tip,y+span,sign,1,len,half);
    }
}
