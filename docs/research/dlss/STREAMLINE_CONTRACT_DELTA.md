# Streamline contract delta — 2.14.1 → 2.14.16

Date: 2026-12-06. Evidence: CONFIRMED (public file content comparison), not black-box observation.

- Prior release tag v2.14.1, commit `2122257e0fce486f91b385aa63b9a09b0a34b363`.
- Current pinned tag v2.14.16, commit `625db07d4bca5abc67d781c42af7e7fb0761f1b6`.
- Official release list: https://github.com/NVIDIA-RTX/Streamline/releases. The 2.14.1 release describes VSync/limiter support for Dynamic MFG and VK_NV_low_latency2; 2.14.16 lists bug fixes and stability improvements.
- Method: fetched full text of each file at both tags, compared exact blob SHA and text equality after replacing only the corresponding version literal. No proprietary binary inspection.

| Path | v2.14.1 blob SHA | v2.14.16 blob SHA | Result |
|---|---|---|---|
| docs/ProgrammingGuideDLSS.md | dc8b15eae366439a5ecaa90f117433a03a4d3b9a | 9ae2b6cfa41700fe1df67dcbd5a6916845e9e4e1 | Version literal only |
| docs/ProgrammingGuideDLSS_G.md | a396983276941442401ca34137d8815c85872d8b | 70768705a9c7fc4ec2f8735c5cae5a47b1179809 | Version literal only |
| docs/ProgrammingGuideDLSS_RR.md | 2a45a040cd8a672ecb03df94e38c13457d26547f | c10e772bcaae50d051c6a1d3ac3cfb53f78febf8 | Version literal only |
| docs/ProgrammingGuideReflex.md | 6ec68dd52d3e43a672d201d617e0c2583925b9b9 | 534a9607e4264afb90b9a451d64df6f54372b895 | Version literal only |
| include/sl_consts.h | 15589e577df98edcbba1fcdb54e9b6cfbdc409b7 | same | Identical |
| include/sl_dlss.h | 9a875bd4f843fdd594ee1afd01eef8060b75b0f4 | same | Identical |
| include/sl_dlss_g.h | 67ba0a0505e4df314aeb9695f61ea3787dc26132 | same | Identical |
| include/sl_dlss_d.h | f17cab37510b835e4bb231a9a5e93843290f4ce5 | same | Identical |
| include/sl_reflex.h | ad821fe648c151681d047014441fc112789df58a | same | Identical |

INFERRED: no migration of the documented MotionFG design is required merely due to the selected public contract delta. The result is limited to these nine files; it says nothing about hidden models, weights, implementation performance, drivers or binary behavior. No RTX A/B measurements were performed. Public contract audit can inform independent host-side implementation; physical validation and independent reviewer sign-off remain open.
