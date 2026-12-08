# DLSS Knowledge Pack

Версия 0.1 · 2026-12-06 · статус: первичная структурированная редакция; RTX black-box validation не выполнена.

## Назначение
База выполняет К1.6–К1.7 ТЗ MotionFG AI Agent v1.2. Она разделяет SR, DLAA, FG, MFG/Dynamic MFG, Ray Reconstruction, Reflex и DLSS 5; описывает публично проверяемые контракты и отдельно отмечает неизвестные закрытые детали NVIDIA.

## Порядок чтения
1. [SOURCE_REGISTER](SOURCE_REGISTER.md) — первоисточники, версии, лицензии и claims.
2. [DLSS_TAXONOMY](DLSS_TAXONOMY.md) и [DLSS_VERSION_HISTORY](DLSS_VERSION_HISTORY.md).
3. [SR/DLAA](SR_DLAA.md), [FG/MFG](FRAME_GENERATION.md), [RR](RAY_RECONSTRUCTION.md), [Reflex](REFLEX_LATENCY.md), [DLSS 5](DLSS5_NEURAL_RENDERING.md).
4. [INPUT_OUTPUT_CONTRACTS](INPUT_OUTPUT_CONTRACTS.md), [ANDROID_FEASIBILITY](ANDROID_FEASIBILITY.md).
5. [BEHAVIOR_ARTIFACT_ATLAS](BEHAVIOR_ARTIFACT_ATLAS.md), [INDEPENDENT_DESIGN](INDEPENDENT_DESIGN.md).
6. [LEARNING_CHECKS](LEARNING_CHECKS.md), [CHANGELOG](CHANGELOG.md).
7. [STREAMLINE_CONTRACT_DELTA](STREAMLINE_CONTRACT_DELTA.md) — comparison of pinned public guides and headers.

## Evidence labels
- CONFIRMED — прямо подтверждено первичным публичным источником или открытым API.
- OBSERVED — измерено в воспроизводимом эксперименте; указывать стенд и метод.
- INFERRED — инженерный вывод из публичных контрактов/наблюдений.
- HYPOTHESIS — проверяемое предположение.
- UNKNOWN-NOT-PUBLIC — публичных данных недостаточно; не заполнять догадками.

## Ключевые границы
- MediaProjection передаёт уже сведённое изображение; он не предоставляет исходные game-engine depth, object motion vectors, camera matrices, jitter sequence, ray samples или отдельные HUD/UI layers.
- Screen-space optical flow не равен engine-provided motion vectors.
- DLSS 5 — отдельная 3D-guided neural-rendering stage, не SR и не FG.
- Streamline SDK 2.14.16 предназначен для Windows/D3D/Vulkan интеграций; это не Android runtime и не библиотека для включения в MotionFG.
- NVIDIA цифры latency/FPS/quality не переносятся на Android без собственных измерений.

## Текущее состояние
Dossier, I/O matrix, behavior atlas, independent design и CPU benchmark находятся также в docs/research/. Этот knowledge pack дополняет их тематическими модулями. RTX A/B, DLSS SDK runtime experiments и тесты на физическом Android GPU не проводились в рамках текущего этапа.

Перед изменением архитектуры открывать актуальные версии первичных документов, фиксировать tag/commit и дату доступа в SOURCE_REGISTER, обновлять guide и CHANGELOG, затем проходить LEARNING_CHECKS.

## Автоматический контроль комплектности

`python3 tools/motionfg_knowledge_pack.py` checks documents, local file links, source IDs and all 16 learning answer references and evidence labels. Structural validation is not independent factual review, external link verification, licensing clearance or physical qualification.
