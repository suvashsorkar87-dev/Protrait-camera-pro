package com.example.camera.gl

/**
 * GLSL ES 2.0 shaders optimized for Mali-G72 / Exynos 9611 mobile GPUs.
 *
 * Pipeline:
 * 1. OES Copy -> Full-res linear RGB frame with sensor matrix, aspect fill, zoom & mirroring.
 * 2. Temporal Night Accumulation (active in Night Mode) -> Reduces low-light noise cleanly.
 * 3. Mask Refinement -> Exponential temporal smoothing + edge-aware joint bilateral hair/body snap.
 * 4. Bokeh Downsample -> Half-res pass with specular highlight preservation for creamy bokeh discs.
 * 5. Two-Pass Vogel Spiral Bokeh -> 12-tap golden-angle circular aperture blur (real optical discs).
 * 6. Composite + Cinematic Grade -> Sharp foreground, bokeh background, Portrait Lighting,
 *    Smart HDR highlight/shadow recovery, natural skin-preserving clarity & color grading.
 */
object GlShaders {

    const val FULLSCREEN_VERTEX = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        uniform mat4 uTexMatrix;
        uniform vec2 uScale;
        uniform vec2 uFlip;
        varying vec2 vTexCoord;
        varying vec2 vUv;
        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vec2 centered = (aTexCoord - 0.5) * uScale * uFlip + 0.5;
            vTexCoord = (uTexMatrix * vec4(centered, 0.0, 1.0)).xy;
            vUv = aTexCoord;
        }
    """

    const val SIMPLE_VERTEX = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        varying vec2 vUv;
        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vUv = aTexCoord;
        }
    """

    const val OES_COPY_FRAGMENT = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uTexture;
        varying vec2 vTexCoord;
        void main() {
            vec2 uv = clamp(vTexCoord, 0.001, 0.999);
            gl_FragColor = texture2D(uTexture, uv);
        }
    """

    // Temporal accumulation for genuine Night Mode multi-frame noise reduction
    const val NIGHT_ACCUM_FRAGMENT = """
        precision mediump float;
        uniform sampler2D uCurrentTex;
        uniform sampler2D uPrevAccumTex;
        uniform float uBlendFactor;
        varying vec2 vUv;
        void main() {
            vec3 curr = texture2D(uCurrentTex, vUv).rgb;
            vec3 prev = texture2D(uPrevAccumTex, vUv).rgb;
            // Motion-aware weight prevents ghosting when camera moves
            float diff = length(curr - prev);
            float adaptive = mix(uBlendFactor, 0.0, smoothstep(0.06, 0.22, diff));
            vec3 outCol = mix(curr, prev, adaptive);
            gl_FragColor = vec4(outCol, 1.0);
        }
    """

    // Joint bilateral + temporal smoothing pass for accurate hair & shoulder edge tracking
    const val MASK_REFINE_FRAGMENT = """
        precision mediump float;
        uniform sampler2D uRawMaskTex;
        uniform sampler2D uPrevMaskTex;
        uniform sampler2D uGuideTex;
        uniform vec2 uTexelSize;
        uniform float uTemporalAlpha;
        uniform float uResetTemporal;
        uniform mat3 uMaskUvTransform;
        varying vec2 vUv;

        float luma(vec3 c) {
            return dot(c, vec3(0.299, 0.587, 0.114));
        }

        void main() {
            float centerLuma = luma(texture2D(uGuideTex, vUv).rgb);
            vec2 mUv = (uMaskUvTransform * vec3(vUv, 1.0)).xy;
            float centerMask = texture2D(uRawMaskTex, clamp(mUv, 0.0, 1.0)).r;

            // 9-tap edge-aware joint bilateral filter snaps mask tightly to hair/body contours
            float sum = centerMask * 0.28;
            float wSum = 0.28;
            vec2 offsets[8];
            offsets[0] = vec2(-2.0, 0.0);
            offsets[1] = vec2(2.0, 0.0);
            offsets[2] = vec2(0.0, -2.0);
            offsets[3] = vec2(0.0, 2.0);
            offsets[4] = vec2(-1.4, -1.4);
            offsets[5] = vec2(1.4, -1.4);
            offsets[6] = vec2(-1.4, 1.4);
            offsets[7] = vec2(1.4, 1.4);

            for (int i = 0; i < 8; i++) {
                vec2 sUv = clamp(vUv + offsets[i] * uTexelSize * 1.5, 0.001, 0.999);
                vec2 smUv = clamp((uMaskUvTransform * vec3(sUv, 1.0)).xy, 0.0, 1.0);
                float sMask = texture2D(uRawMaskTex, smUv).r;
                float sLuma = luma(texture2D(uGuideTex, sUv).rgb);
                float rangeW = exp(-abs(sLuma - centerLuma) * 14.0);
                sum += sMask * rangeW;
                wSum += rangeW;
            }
            float refined = sum / wSum;
            // Tighten confidence curve gently for crisp hair separation while staying soft on edges
            refined = smoothstep(0.24, 0.80, refined);

            float prev = texture2D(uPrevMaskTex, vUv).r;
            // Faster response on large movements to avoid trailing blur ghosts
            float delta = abs(refined - prev);
            float alpha = mix(uTemporalAlpha, 0.65, smoothstep(0.18, 0.55, delta));
            float finalMask = (uResetTemporal > 0.5) ? refined : mix(prev, refined, alpha);
            gl_FragColor = vec4(finalMask, finalMask, finalMask, 1.0);
        }
    """

    // Downsample to half-res while boosting bright highlights so bokeh discs sparkle naturally
    const val BOKEH_DOWNSAMPLE_FRAGMENT = """
        precision mediump float;
        uniform sampler2D uTexture;
        uniform vec2 uTexelSize;
        uniform float uHighlightBoost;
        varying vec2 vUv;

        void main() {
            vec2 o = uTexelSize * 0.75;
            vec3 c0 = texture2D(uTexture, clamp(vUv + vec2(-o.x, -o.y), 0.001, 0.999)).rgb;
            vec3 c1 = texture2D(uTexture, clamp(vUv + vec2( o.x, -o.y), 0.001, 0.999)).rgb;
            vec3 c2 = texture2D(uTexture, clamp(vUv + vec2(-o.x,  o.y), 0.001, 0.999)).rgb;
            vec3 c3 = texture2D(uTexture, clamp(vUv + vec2( o.x,  o.y), 0.001, 0.999)).rgb;
            vec3 avg = (c0 + c1 + c2 + c3) * 0.25;
            // Weight bright specular points higher for authentic DSLR disc bokeh
            float lum = dot(avg, vec3(0.299, 0.587, 0.114));
            float boost = 1.0 + pow(max(lum - 0.58, 0.0), 1.6) * uHighlightBoost;
            gl_FragColor = vec4(avg * boost, 1.0);
        }
    """

    // Golden-angle Vogel spiral disc bokeh pass (real circular aperture kernel, Mali-G72 friendly)
    const val VOGEL_BOKEH_FRAGMENT = """
        precision mediump float;
        uniform sampler2D uTexture;
        uniform sampler2D uMaskTex;
        uniform vec2 uTexelSize;
        uniform float uRadius;
        uniform float uAngleOffset;
        varying vec2 vUv;

        void main() {
            if (uRadius < 0.001) {
                gl_FragColor = texture2D(uTexture, vUv);
                return;
            }
            // Golden angle = 2.39996323 rad
            vec3 acc = vec3(0.0);
            float wTotal = 0.0;

            vec3 center = texture2D(uTexture, vUv).rgb;
            float centerLum = dot(center, vec3(0.299, 0.587, 0.114));
            float cw = 0.8 + centerLum * 0.6;
            acc += center * cw;
            wTotal += cw;

            // 12-tap Vogel spiral disc for fast, smooth circular bokeh
            for (int i = 1; i <= 12; i++) {
                float fi = float(i);
                float r = sqrt(fi / 12.0) * uRadius;
                float theta = fi * 2.39996323 + uAngleOffset;
                vec2 offset = vec2(cos(theta), sin(theta)) * r * uTexelSize;
                vec2 sampleUv = clamp(vUv + offset, 0.002, 0.998);
                vec3 sc = texture2D(uTexture, sampleUv).rgb;
                float sMask = texture2D(uMaskTex, sampleUv).r;
                // Prevent foreground subject colors from bleeding into background bokeh halo
                float bgWeight = 1.0 - sMask * 0.82;
                float lum = dot(sc, vec3(0.299, 0.587, 0.114));
                float bokehWeight = bgWeight * (0.75 + pow(lum, 2.2) * 1.15);
                acc += sc * bokehWeight;
                wTotal += bokehWeight;
            }

            gl_FragColor = vec4(acc / max(wTotal, 0.001), 1.0);
        }
    """

    // Final composite: foreground + bokeh + Portrait Lighting + Smart HDR + Natural Skin + Color Grade
    const val COMPOSITE_GRADE_FRAGMENT = """
        precision mediump float;
        uniform sampler2D uSharpTex;
        uniform sampler2D uBlurTex;
        uniform sampler2D uMaskTex;
        uniform vec2 uTexelSize;

        uniform float uBokehEnabled;
        uniform float uBlurStrength;
        uniform int uLightingMode;
        uniform int uColorGrade;
        uniform float uSmartHdr;
        uniform float uPreserveSkin;
        uniform float uNightBoost;

        varying vec2 vUv;

        float luma(vec3 c) {
            return dot(c, vec3(0.299, 0.587, 0.114));
        }

        // Filmic Smart HDR shadow lift + highlight roll-off (preserves natural detail)
        vec3 applySmartHdr(vec3 c, float strength) {
            if (strength < 0.01) return c;
            float lum = luma(c);
            // Gentle shadow recovery
            float shadowLift = (1.0 - smoothstep(0.0, 0.42, lum)) * 0.14 * strength;
            // Smooth highlight compression (prevents blown sky/forehead highlights)
            float highlightCompress = smoothstep(0.68, 1.0, lum) * 0.12 * strength;
            vec3 mapped = c + shadowLift - highlightCompress;
            // Slight S-curve contrast recovery so image never looks flat
            vec3 sCurve = mapped * mapped * (3.0 - 2.0 * mapped);
            return clamp(mix(mapped, sCurve, 0.18 * strength), 0.0, 1.0);
        }

        // Subtle micro-contrast that keeps authentic skin pores & hair strands crisp (no plastic smoothing)
        vec3 applyNaturalClarity(vec3 sharp, vec2 uv, vec2 texel, float strength) {
            if (strength < 0.01) return sharp;
            vec3 n = texture2D(uSharpTex, clamp(uv + vec2(0.0, texel.y), 0.001, 0.999)).rgb;
            vec3 s = texture2D(uSharpTex, clamp(uv - vec2(0.0, texel.y), 0.001, 0.999)).rgb;
            vec3 e = texture2D(uSharpTex, clamp(uv + vec2(texel.x, 0.0), 0.001, 0.999)).rgb;
            vec3 w = texture2D(uSharpTex, clamp(uv - vec2(texel.x, 0.0), 0.001, 0.999)).rgb;
            vec3 blur = (n + s + e + w) * 0.25;
            vec3 detail = sharp - blur;
            // Mild sharpening boost keeps eyelashes, hair, and skin texture natural
            return clamp(sharp + detail * (0.28 * strength), 0.0, 1.0);
        }

        vec3 applyColorGrade(vec3 c, int grade) {
            float lum = luma(c);
            if (grade == 1) {
                // Rich Contrast
                vec3 sc = c * c * (3.0 - 2.0 * c);
                return clamp(mix(c, sc, 0.35), 0.0, 1.0);
            } else if (grade == 2) {
                // Vibrant (protects natural skin tones via saturation damping in warm midtones)
                float skinHint = smoothstep(0.02, 0.16, c.r - c.b) * smoothstep(0.25, 0.85, lum);
                float satBoost = mix(1.24, 1.08, skinHint);
                return clamp(mix(vec3(lum), c, satBoost), 0.0, 1.0);
            } else if (grade == 3) {
                // Warm golden tone
                return clamp(c * vec3(1.06, 1.01, 0.93) + vec3(0.015, 0.005, -0.01), 0.0, 1.0);
            } else if (grade == 4) {
                // Cool crisp editorial
                return clamp(c * vec3(0.95, 1.0, 1.07) + vec3(-0.005, 0.0, 0.015), 0.0, 1.0);
            } else if (grade == 5) {
                // Cinematic Teal & Orange
                vec3 shadows = vec3(0.90, 0.98, 1.08);
                vec3 highlights = vec3(1.09, 1.01, 0.91);
                vec3 graded = c * mix(shadows, highlights, smoothstep(0.18, 0.78, lum));
                return clamp(mix(vec3(lum), graded, 1.12), 0.0, 1.0);
            } else if (grade == 6) {
                // Rich Monochrome
                float bw = smoothstep(0.03, 0.97, lum);
                return vec3(bw);
            }
            // Standard (subtle natural color depth)
            return clamp(mix(vec3(lum), c, 1.04), 0.0, 1.0);
        }

        void main() {
            vec3 sharp = texture2D(uSharpTex, vUv).rgb;
            vec3 outCol = sharp;

            if (uBokehEnabled > 0.5 && uBlurStrength > 0.01) {
                vec3 blurred = texture2D(uBlurTex, vUv).rgb;
                // Re-compress highlight boost softly to prevent unnatural clipping
                blurred = blurred / (1.0 + max(luma(blurred) - 0.95, 0.0) * 0.45);
                float mask = texture2D(uMaskTex, vUv).r;
                // Soft blend proportional to aperture blur strength
                float blendEdge = smoothstep(0.18, 0.85, mask);
                outCol = mix(blurred, sharp, blendEdge);

                // Subtle optical edge darkening on very wide apertures (f/1.4 - f/2.0)
                float dist = distance(vUv, vec2(0.5));
                float vig = 1.0 - smoothstep(0.38, 0.88, dist) * 0.16 * uBlurStrength;
                outCol *= vig;

                // Portrait Lighting Modes
                if (uLightingMode == 1) {
                    // Studio Light: gentle facial key brightness + warm glow
                    float fgBoost = blendEdge * 0.09;
                    outCol = clamp(outCol * (1.0 + fgBoost), 0.0, 1.0);
                    outCol = mix(outCol, outCol * vec3(1.03, 1.01, 0.99), blendEdge * 0.5);
                } else if (uLightingMode == 2) {
                    // Contour Light: dramatic directional contrast on subject
                    float lum = luma(outCol);
                    float side = smoothstep(0.18, 0.82, vUv.x);
                    float contour = mix(0.86, 1.12, side);
                    outCol = mix(outCol * 0.82, clamp(outCol * contour + (lum - 0.45) * 0.08, 0.0, 1.0), blendEdge);
                } else if (uLightingMode == 3) {
                    // Stage Light: deep obsidian backdrop with crisp spot-lit subject
                    vec3 stageBg = vec3(0.02, 0.02, 0.03);
                    outCol = mix(stageBg, clamp(sharp * 1.08, 0.0, 1.0), smoothstep(0.32, 0.78, mask));
                } else if (uLightingMode == 4) {
                    // Stage Light Mono
                    float bw = smoothstep(0.04, 0.95, luma(sharp) * 1.1);
                    vec3 stageBg = vec3(0.015);
                    outCol = mix(stageBg, vec3(bw), smoothstep(0.32, 0.78, mask));
                } else if (uLightingMode == 5) {
                    // High-Key Light Mono
                    float bw = smoothstep(0.06, 0.92, luma(sharp) * 1.14 + 0.03);
                    vec3 whiteBg = vec3(0.96, 0.96, 0.97);
                    outCol = mix(whiteBg, vec3(bw), smoothstep(0.30, 0.78, mask));
                }
            }

            // Night mode shadow & exposure lift
            if (uNightBoost > 0.01) {
                float lum = luma(outCol);
                float lift = pow(max(outCol.r, max(outCol.g, outCol.b)), 0.82) - max(outCol.r, max(outCol.g, outCol.b));
                outCol = clamp(outCol * (1.0 + 0.22 * uNightBoost) + lift * 0.35 * uNightBoost, 0.0, 1.0);
                // Keep night sky crisp
                outCol = mix(outCol, outCol * 1.04, smoothstep(0.15, 0.7, lum));
            }

            // Natural skin-preserving detail & Smart HDR tone mapping
            outCol = applyNaturalClarity(outCol, vUv, uTexelSize, uPreserveSkin);
            outCol = applySmartHdr(outCol, uSmartHdr);
            outCol = applyColorGrade(outCol, uColorGrade);

            gl_FragColor = vec4(outCol, 1.0);
        }
    """
}
