# План полноценного переноса Motion FG на Vulkan

## Текущее состояние

Рендерер RC3 остаётся OpenGL ES 3.0. В коде нет Vulkan device, Android surface/swapchain, Vulkan command queues, SPIR-V модулей или JNI/NDK renderer. Поэтому RC3 нельзя называть Vulkan-версией.

## Почему нельзя заменить GLES одним вызовом

Захват сейчас заканчивается на `SurfaceTexture` и `GL_TEXTURE_EXTERNAL_OES`. Это GLES-ресурс; Vulkan не может использовать его как обычный `VkImage` без отдельного механизма меж API-совместимости. Для Vulkan-пути захват нужно перестроить на `ImageReader`/`AHardwareBuffer` и импортировать буферы через Android Vulkan external-memory extension, соблюдая acquire/release и fence/semaphore синхронизацию.

## Архитектура целевого Vulkan renderer

1. **JNI/NDK слой** — нативная библиотека C++ владеет Vulkan instance, physical device, logical device, очередями, command pools и descriptor pools. Java остаётся ответственна за MediaProjection, UI и lifecycle.
2. **Поверхности** — `ANativeWindow_fromSurface()` получает Android native window; создаются `VK_KHR_android_surface` surface и swapchain. На resize/rotation swapchain пересоздаётся только после корректного ожидания старых GPU работ.
3. **Захват** — заменить OES `SurfaceTexture` на `ImageReader` с аппаратными буферами. Буфер импортируется в `VkImage` через `VK_ANDROID_external_memory_android_hardware_buffer`, с явным контролем владения и синхронизации.
4. **GPU render graph** — отдельные проходы SPIR-V для декодирования цвета, downsample/luma, coarse flow, fine flow, forward/backward confidence, scene cut, reconstruction, EASU/RCAS и present.
5. **Планировщик и синхронизация** — timeline/binary semaphores, fences, 2–3 кадра in flight, ограниченное количество временных ресурсов, корректная обработка device lost и swapchain out-of-date.
6. **Профилирование** — GPU timestamp queries для каждого прохода и сравнение задержки/энергопотребления с GLES на Adreno, Mali и Samsung Xclipse.
7. **Совместимость** — runtime-проверка Vulkan device/features/extensions и сохранение GLES fallback для устройств без требуемых функций.

## Критерии принятия порта

- Сборка arm64-v8a и armeabi-v7a там, где это нужно; проверка minSdk и NDK ABI.
- Vulkan validation layers на тестовых сборках: отсутствие descriptor/layout/synchronization/lifetime ошибок.
- Сравнительные тесты кадров на синтетических сценах: горизонтальное/вертикальное движение, диагонали, тонкий текст, частицы, резкие cuts, перекрытия, HDR/SDR.
- Не меньше 30 минут непрерывной работы на нескольких GPU без утечки `VkImage`, descriptor или command buffer.
- Только после этого Vulkan можно сделать основным backend; GLES оставить fallback.

## Что требуется для реализации

Android NDK, CMake, Vulkan headers/loader, SPIR-V compiler (`glslc`/`glslangValidator`), Android SDK и реальные устройства с разными GPU. Текущая среда RC3 не содержит SDK/NDK или GLSL/SPIR-V compiler, поэтому нативный renderer нельзя здесь честно собрать и проверить.
