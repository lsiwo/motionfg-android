# Source Register

Дата доступа: 2026-12-06. URL ведут на первичные страницы или версионируемые документы. Если точная дата публикации не указана издателем, это отмечено явно.

| ID | Источник / издатель | Публикация / версия | URL | Лицензия / условия | Подтверждаемые claims |
|---|---|---|---|---|---|
| S01 | NVIDIA Developer — DLSS overview | Динамическая страница; доступ 2026-12-06 | https://developer.nvidia.com/rtx/dlss | Страница не определяет лицензию SDK | Различие SR, DLAA, FG, MFG, Dynamic MFG, RR; до пяти generated frames на поддерживаемых RTX 50 / RTX PRO Blackwell |
| S02 | NVIDIA-RTX/Streamline — release | SDK v2.14.16; tag v2.14.16; full commit 625db07d4bca5abc67d781c42af7e7fb0761f1b6; release listing 16 Oct (year not stated in release page content) | https://github.com/NVIDIA-RTX/Streamline/releases/tag/v2.14.16 | Проверить LICENSE в выбранном tag; README говорит, что DLSS-G plugin поставляется как prebuilt-only | Точная версия SDK и release identity |
| S03 | Streamline — DLSS SR guide | v2.14.16 по опубликованному guide content; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS.md | Не копировать большие фрагменты; проверить LICENSE | SR resource tags, depth/MV/color/output, exposure, MV scale, jitter/constants |
| S04 | Streamline — DLSS-G guide | v2.14.16; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS_G.md | Проверить LICENSE; DLSS-G plugin proprietary/prebuilt according to README | FG inputs, frame/present coordination, HUD/UI recomposition, capability/state, MFG/pacing |
| S05 | Streamline — DLSS-RR guide | v2.14.16; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS_RR.md | Проверить LICENSE | RR integration/resource tags and version-specific requirements |
| S06 | Streamline — Reflex guide | v2.14.16; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideReflex.md | Проверить LICENSE | Reflex state/capabilities, low-latency support, sleep and PCL markers |
| S07 | NVIDIA ADLR — DLSS 5: Generative Neural Rendering | Published 2026-09-01 | https://research.nvidia.com/labs/adlr/DLSS5/ | Research page/paper; cite, do not reproduce | 3D-guided neural rendering, one-step pixel-space diffusion, current frame + engine MVs + carried temporal state + artistic direction; renderer-derived consistency supervision |
| S08 | NVIDIA Developer Blog — DLSS 4.5 | Published 2026-01-14; Ike Nnoli | https://developer.nvidia.com/blog/nvidia-dlss-4-5-delivers-super-resolution-upgrades-and-new-dynamic-multi-frame-generation/ | Publisher content | Second-generation Transformer SR and Dynamic MFG announcement |
| S09 | NVIDIA Developer — Reflex SDK | Dynamic page; access 2026-12-06 | https://developer.nvidia.com/performance-rendering-tools/reflex | Publisher content | Reflex Low Latency synchronizes CPU/GPU pipelines for just-in-time rendering; separate measurement markers |
| S10 | Android Developers — MediaProjection | Current guide; access 2026-12-06 | https://developer.android.com/media/grow/media-projection | Android documentation | Projection lifecycle, foreground service, callback and user-visible capture behavior |
| S11 | Android Developers — Android 14 behavior changes | API 34+; access 2026-12-06 | https://developer.android.com/about/versions/14/behavior-changes-14 | Android documentation | Per-session consent, one createVirtualDisplay per MediaProjection instance, resize/setSurface, onStop cleanup |
| S12 | ONNX Runtime — Android build | Current guide; access 2026-12-06 | https://onnxruntime.ai/docs/build/android.html | Check exact package/dependencies | Android build path and optional NNAPI/QNN EP |
| S13 | ONNX Runtime — QNN EP | Current guide; access 2026-12-06 | https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html | Qualcomm SDK has separate terms | Qualcomm-only execution provider; chipset/runtime requirements are version-specific |
| S14 | Khronos — OpenGL ES registry | Current registry; access 2026-12-06 | https://registry.khronos.org/OpenGL/index_es.php | Khronos specifications and stated terms | GLES API specification; not evidence of device-specific extension support |

## Source quality and pinning
High quality: official NVIDIA Streamline guides/releases, NVIDIA Research, Android Developers and Khronos specifications. Product/blog pages support product-level claims, not all API details. Forums, AI summaries and search snippets are not sole evidence.

The release page identifies v2.14.16 and commit prefix 625db07. The online rendered GitHub guide can be cached at an older version; for engineering use, fetch the exact files from the v2.14.16 tag and record full commit SHA before treating any field as normative. This register does not claim that every tag-pinned page was locally archived or line-by-line diffed in this commit.

## Open source tasks
- Record full 40-character Streamline tag commit SHA and verify each guide header from that tag.
- Verify Streamline LICENSE and DLSS-G plugin distribution restrictions at the pinned tag.
- Archive SR/FG/RR/Reflex headers and changelog entries that changed each contract.
- Add source records for every scientific paper/patent used by the independent algorithm design.
