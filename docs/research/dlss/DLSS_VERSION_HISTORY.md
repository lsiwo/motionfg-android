# DLSS Version History

Версия 0.1 · дата среза 2026-12-06. Выборочная история по официальным публичным материалам, не полный список драйверов/моделей/игр.

| Период / поколение | Публично описанное изменение | Evidence |
|---|---|---|
| DLSS 1.x | Раннее семейство AI super-resolution; детали конкретной модели и интеграции следует сверять с историческими документами соответствующей версии | CONFIRMED at product-history level; historical SDK archive still needed |
| DLSS 2.x | Temporal Super Resolution became a renderer-integrated reconstruction path using motion/depth and prior-frame information | CONFIRMED at public product/SDK level; do not infer hidden network internals |
| DLSS 3 | Frame Generation introduced as separate frame-synthesis/presentation feature; Reflex integration is important for responsiveness | CONFIRMED at product/integration level |
| DLSS 3.5 | Ray Reconstruction publicly introduced for ray-traced image reconstruction/denoising | CONFIRMED at product level; exact resource contract is versioned |
| DLSS 4 | Multi Frame Generation and Transformer SR model announced; MFG support is hardware/configuration-specific | CONFIRMED at product level |
| DLSS 4.5 (2026-01-14) | Second-generation Transformer SR and Dynamic MFG announced | CONFIRMED: NVIDIA Developer Blog [S08] |
| Streamline SDK 2.14.16 | Current source baseline identified by official Streamline release page, tag v2.14.16 / commit 625db07d4bca5abc67d781c42af7e7fb0761f1b6 | CONFIRMED: [S02]; full SHA and v2.14.16 headers verified |
| DLSS 5 (2026-09-01) | Separate 3D-guided neural-rendering stage described in NVIDIA ADLR research page | CONFIRMED: [S07] |

## Versioning rules
1. Product generation, Streamline SDK version, NGX version, driver version and game integration version are separate axes.
2. Never infer that a newer Streamline tag changes every plugin contract identically.
3. For each implementation field, record exact guide path, tag/commit and relevant section.
4. Historical public capability does not prove current availability on another GPU/OS.
5. NVIDIA product page states up to five generated frames per rendered frame on supported GeForce RTX 50 Series and RTX PRO Blackwell Generation GPUs with fifth-generation Tensor Cores. This is NVIDIA product capability, not a MotionFG target or guarantee [S01].

## Gaps
Need a source-backed timeline with dated release notes for DLSS 1.x–4.0, hardware matrix by product generation, exact NGX version mapping and changelog references. This table is not exhaustive.
