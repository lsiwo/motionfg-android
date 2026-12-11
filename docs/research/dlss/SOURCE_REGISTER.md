# Source Register

Дата доступа: 2026-12-06. URL ведут на первичные страницы или версионируемые документы. Если точная дата публикации не указана издателем, это отмечено явно.

| ID | Источник / издатель | Публикация / версия | URL | Лицензия / условия | Подтверждаемые claims |
|---|---|---|---|---|---|
| S01 | NVIDIA Developer — DLSS overview | Динамическая страница; доступ 2026-12-06 | https://developer.nvidia.com/rtx/dlss | Страница не определяет лицензию SDK | Различие SR, DLAA, FG, MFG, Dynamic MFG, RR; до пяти generated frames на поддерживаемых RTX 50 / RTX PRO Blackwell |
| S02 | NVIDIA-RTX/Streamline — release | SDK v2.14.16; tag v2.14.16; full commit 625db07d4bca5abc67d781c42af7e7fb0761f1b6; release listing 16 Oct (year not stated in release page content) | https://github.com/NVIDIA-RTX/Streamline/releases/tag/v2.14.16 | Root license.txt contains MIT-style grant for covered source files and separately references NSight Perf SDK license for sl_nvperf files; README says DLSS-G plugin is prebuilt-only | Точная версия SDK и release identity |
| S03 | Streamline — DLSS SR guide | v2.14.16 по опубликованному guide content; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS.md | Pinned tag license.txt and per-file headers: MIT-style grant for covered source files; sl_nvperf files are separately governed by the NSight Perf SDK license | SR resource tags, depth/MV/color/output, exposure, MV scale, jitter/constants |
| S04 | Streamline — DLSS-G guide | v2.14.16; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS_G.md | DLSS-G plugin is prebuilt-only and not in source tree; do not assume source-header license covers its binary | FG inputs, frame/present coordination, HUD/UI recomposition, capability/state, MFG/pacing |
| S05 | Streamline — DLSS-RR guide | v2.14.16; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideDLSS_RR.md | Pinned tag license.txt / per-file headers; verify any separately distributed binary/package terms | RR integration/resource tags and version-specific requirements |
| S06 | Streamline — Reflex guide | v2.14.16; tag v2.14.16 | https://github.com/NVIDIA-RTX/Streamline/blob/v2.14.16/docs/ProgrammingGuideReflex.md | Pinned tag license.txt / per-file headers; verify any separately distributed binary/package terms | Reflex state/capabilities, low-latency support, sleep and PCL markers |
| S07 | NVIDIA ADLR — DLSS 5: Generative Neural Rendering | Published 2026-09-01 | https://research.nvidia.com/labs/adlr/DLSS5/ | Research page/paper; cite, do not reproduce | 3D-guided neural rendering, one-step pixel-space diffusion, current frame + engine MVs + carried temporal state + artistic direction; renderer-derived consistency supervision |
| S08 | NVIDIA Developer Blog — DLSS 4.5 | Published 2026-01-14; Ike Nnoli | https://developer.nvidia.com/blog/nvidia-dlss-4-5-delivers-super-resolution-upgrades-and-new-dynamic-multi-frame-generation/ | Publisher content | Second-generation Transformer SR and Dynamic MFG announcement |
| S09 | NVIDIA Developer — Reflex SDK | Dynamic page; access 2026-12-06 | https://developer.nvidia.com/performance-rendering-tools/reflex | Publisher content | Reflex Low Latency synchronizes CPU/GPU pipelines for just-in-time rendering; separate measurement markers |
| S10 | Android Developers — MediaProjection | Current guide; access 2026-12-06 | https://developer.android.com/media/grow/media-projection | Android documentation | Projection lifecycle, foreground service, callback and user-visible capture behavior |
| S11 | Android Developers — Android 14 behavior changes | API 34+; access 2026-12-06 | https://developer.android.com/about/versions/14/behavior-changes-14 | Android documentation | Per-session consent, one createVirtualDisplay per MediaProjection instance, resize/setSurface, onStop cleanup |
| S12 | ONNX Runtime — Android build | Current guide; access 2026-12-06 | https://onnxruntime.ai/docs/build/android.html | Check exact package/dependencies | Android build path and optional NNAPI/QNN EP |
| S13 | ONNX Runtime — QNN EP | Current guide; access 2026-12-06 | https://onnxruntime.ai/docs/execution-providers/QNN-ExecutionProvider.html | Qualcomm SDK has separate terms | Qualcomm-only execution provider; chipset/runtime requirements are version-specific |
| S14 | Khronos — OpenGL ES registry | Current registry; access 2026-12-06 | https://registry.khronos.org/OpenGL/index_es.php | Khronos specifications and stated terms | GLES API specification; not evidence of device-specific extension support |
| S15 | Teed & Deng — RAFT, ECCV 2020 | ECCV 2020 | https://www.ecva.net/papers/eccv_2020/papers_ECCV/html/3526_ECCV_2020_paper.php | Academic paper; code/model licenses are separate | Per-pixel features, multi-scale all-pairs 4D correlation volumes, recurrent flow updates |
| S16 | Huang et al. — RIFE, ECCV 2022 | ECCV 2022 | https://www.ecva.net/papers/eccv_2022/papers_ECCV/html/95_ECCV_2022_paper.php | Academic paper; code/model licenses are separate | IFNet estimates intermediate flows end-to-end; privileged distillation; arbitrary timestep encoding |
| S17 | Niklaus & Liu — Softmax Splatting, CVPR 2020 | CVPR 2020 | https://openaccess.thecvf.com/content_CVPR_2020/html/Niklaus_Softmax_Splatting_for_Video_Frame_Interpolation_CVPR_2020_paper.html | Academic paper; code/model licenses are separate | Forward-warp collision handling with softmax splatting, flow-based interpolation |
| S18 | Bao et al. — DAIN, CVPR 2019 | CVPR 2019 | https://openaccess.thecvf.com/content_CVPR_2019/html/Bao_Depth-Aware_Video_Frame_Interpolation_CVPR_2019_paper.html | Academic paper; code/model licenses are separate | Depth-aware flow projection to handle occlusion/foreground-background visibility in interpolation |
| S19 | Android Developers — GLES30 API reference | Android API reference; access 2026-12-06 | https://developer.android.com/reference/android/opengl/GLES30 | Android API documentation | Pixel-pack buffers, fence sync, zero-timeout client wait, map-buffer-range return type, PBO-offset glReadPixels overload |

## Source quality and pinning

Pinned Streamline v2.14.16 commit: 625db07d4bca5abc67d781c42af7e7fb0761f1b6. Retrieved blob IDs at this tag: license.txt 32b1654790d552e70194f70f9717f0eedfcb8f22; README.md 509f8cb476342c5e5bfb5536b50e2391b5f127e6; SR guide 9ae2b6cfa41700fe1df67dcbd5a6916845e9e4e1; FG guide 70768705a9c7fc4ec2f8735c5cae5a47b1179809; RR guide c10e772bcaae50d051c6a1d3ac3cfb53f78febf8; Reflex guide 534a9607e4264afb90b9a451d64df6f54372b895; headers sl_consts.h 15589e577df98edcbba1fcdb54e9b6cfbdc409b7, sl_dlss.h 9a875bd4f843fdd594ee1afd01eef8060b75b0f4, sl_dlss_g.h 67ba0a0505e4df314aeb9695f61ea3787dc26132, sl_dlss_d.h f17cab37510b835e4bb231a9a5e93843290f4ce5, sl_reflex.h ad821fe648c151681d047014441fc112789df58a. Blob IDs are content identifiers, not individual commit IDs.


High quality: official NVIDIA Streamline guides/releases, NVIDIA Research, Android Developers and Khronos specifications. Product/blog pages support product-level claims, not all API details. Forums, AI summaries and search snippets are not sole evidence.

The release page and pinned tag identify v2.14.16; the exact full commit and the relevant guide/header blob IDs above were fetched from the v2.14.16 ref. The online rendered GitHub pages may be cached at an older version, so use the pinned tag/blob identity rather than a mutable main URL.

## Open source tasks
- Completed comparison of four programming guides and five public headers between v2.14.1 and v2.14.16; see [STREAMLINE_CONTRACT_DELTA](STREAMLINE_CONTRACT_DELTA.md). Closed models/plugins remain outside the evidence.
- Verify the separate terms for any binary package before redistribution; DLSS-G is prebuilt-only and is not included in this repository's source tree.
- Add source records for any additional scientific paper/patent used by the independent algorithm design; initial RAFT/RIFE/Softmax Splatting/DAIN comparison is now recorded.


## Additional independent SR research (2026-12-07)

- S20 — Dong et al., *Learning a Deep Convolutional Network for Image Super-Resolution*, ECCV 2014, authors' project page https://mmlab.ie.cuhk.edu.hk/projects/SRCNN.html . CONFIRMED: learned mapping from LR to HR. Source/weights separately licensed, not downloaded or copied.
- S21 — Shi et al., *Real-Time Single Image and Video Super-Resolution Using an Efficient Sub-Pixel Convolutional Neural Network*, CVPR 2016, proceedings https://www.cv-foundation.org/openaccess/content_cvpr_2016/html/Shi_Real-Time_Single_Image_CVPR_2016_paper.html ; DOI 10.1109/CVPR.2016.207. CONFIRMED: learned subpixel upscaling from LR feature maps. Paper is conceptual reference, not imported implementation. No inference about DLSS private architecture.


## Additional primary architecture and integration evidence (2026-12-08)

- S22 — NVIDIA Corporation, *DLSS 4: Transforming Real-Time Graphics with AI*, technical report (2025), sections 2–5, https://research.nvidia.com/labs/adlr/DLSS4/ . CONFIRMED: neural pair/phase partition, unreliable geometry-motion regions, display-engine pacing, transformer reconstruction and latest-input reprojection. Public report, not a software/model license.
- S23 — NVIDIA Omniverse, ovrtx 0.6.0, *DLSS 5 3D-Guided Neural Rendering*, https://nvidia-omniverse.github.io/ovrtx/0.6.0/sensors/cameras/render_modes/dlss_nr.html . CONFIRMED: experimental integration capability, image/depth/motion/history, LDR behavior, control and history lifecycle. Documentation version 0.6.0; publication date not specified. No redistribution rights inferred.
- S07 follow-up: https://research.nvidia.com/labs/adlr/files/DLSS5_Report.pdf linked on primary project page but retrieval failed on 2026-12-08; PDF contents not verified.
