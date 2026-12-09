/* Standalone research executable. Never linked into the MotionFG renderer. */
#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <android/hardware_buffer.h>
#include <vulkan/vulkan.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include "memory_type.h"

enum { PROBE_OK = 0, PROBE_FAILURE = 1, PROBE_UNSUPPORTED = 77 };
#define HANDLE_TYPE VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID
#define SIZE 64u

static int import_one(VkPhysicalDevice physical) {
    VkPhysicalDeviceProperties device_props;
    vkGetPhysicalDeviceProperties(physical, &device_props);
    if (device_props.apiVersion < VK_API_VERSION_1_1) return PROBE_UNSUPPORTED;
    uint32_t ext_count = 0;
    if (vkEnumerateDeviceExtensionProperties(physical, NULL, &ext_count, NULL) != VK_SUCCESS
            || ext_count == 0 || ext_count > 4096) return PROBE_FAILURE;
    VkExtensionProperties *ext = calloc(ext_count, sizeof(*ext));
    if (!ext) return PROBE_FAILURE;
    VkResult vr = vkEnumerateDeviceExtensionProperties(physical, NULL, &ext_count, ext);
    int has_ahb = 0;
    if (vr == VK_SUCCESS) {
        for (uint32_t i = 0; i < ext_count; ++i) {
            if (!strcmp(ext[i].extensionName,
                        VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME))
                has_ahb = 1;
        }
    }
    free(ext);
    if (vr != VK_SUCCESS) return PROBE_FAILURE;
    if (!has_ahb) return PROBE_UNSUPPORTED;
    uint32_t q_count = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(physical, &q_count, NULL);
    if (!q_count || q_count > 256) return PROBE_UNSUPPORTED;
    VkQueueFamilyProperties *queues = calloc(q_count, sizeof(*queues));
    if (!queues) return PROBE_FAILURE;
    vkGetPhysicalDeviceQueueFamilyProperties(physical, &q_count, queues);
    uint32_t family = UINT32_MAX;
    for (uint32_t i = 0; i < q_count; ++i) {
        if (queues[i].queueCount && (queues[i].queueFlags & VK_QUEUE_COMPUTE_BIT)) {
            family = i;
            break;
        }
    }
    free(queues);
    if (family == UINT32_MAX) return PROBE_UNSUPPORTED;

    VkPhysicalDeviceExternalImageFormatInfo external_info = {
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTERNAL_IMAGE_FORMAT_INFO,
        .handleType = HANDLE_TYPE
    };
    VkPhysicalDeviceImageFormatInfo2 format_info = {
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_IMAGE_FORMAT_INFO_2,
        .pNext = &external_info, .format = VK_FORMAT_R8G8B8A8_UNORM,
        .type = VK_IMAGE_TYPE_2D, .tiling = VK_IMAGE_TILING_OPTIMAL,
        .usage = VK_IMAGE_USAGE_SAMPLED_BIT
    };
    VkAndroidHardwareBufferUsageANDROID ahb_usage = {
        .sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_USAGE_ANDROID
    };
    VkExternalImageFormatProperties external_props = {
        .sType = VK_STRUCTURE_TYPE_EXTERNAL_IMAGE_FORMAT_PROPERTIES,
        .pNext = &ahb_usage
    };
    VkImageFormatProperties2 image_props = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_FORMAT_PROPERTIES_2,
        .pNext = &external_props
    };
    vr = vkGetPhysicalDeviceImageFormatProperties2(physical, &format_info, &image_props);
    if (vr == VK_ERROR_FORMAT_NOT_SUPPORTED) return PROBE_UNSUPPORTED;
    if (vr != VK_SUCCESS) return PROBE_FAILURE;
    if (!(external_props.externalMemoryProperties.externalMemoryFeatures
            & VK_EXTERNAL_MEMORY_FEATURE_IMPORTABLE_BIT)
            || !(external_props.externalMemoryProperties.compatibleHandleTypes & HANDLE_TYPE)
            || image_props.imageFormatProperties.maxExtent.width < SIZE
            || image_props.imageFormatProperties.maxExtent.height < SIZE
            || image_props.imageFormatProperties.maxMipLevels < 1
            || image_props.imageFormatProperties.maxArrayLayers < 1
            || !(image_props.imageFormatProperties.sampleCounts & VK_SAMPLE_COUNT_1_BIT))
        return PROBE_UNSUPPORTED;

    float priority = 1.0f;
    VkDeviceQueueCreateInfo queue_info = {
        .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = family,
        .queueCount = 1, .pQueuePriorities = &priority
    };
    const char *extensions[] = {
        VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME
    };
    VkDeviceCreateInfo device_info = {
        .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1,
        .pQueueCreateInfos = &queue_info, .enabledExtensionCount = 1,
        .ppEnabledExtensionNames = extensions
    };
    VkDevice device = VK_NULL_HANDLE;
    VkImage image = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    AHardwareBuffer *buffer = NULL;
    int status = PROBE_FAILURE;
    vr = vkCreateDevice(physical, &device_info, NULL, &device);
    if (vr != VK_SUCCESS) goto cleanup;
    PFN_vkGetAndroidHardwareBufferPropertiesANDROID get_properties =
        (PFN_vkGetAndroidHardwareBufferPropertiesANDROID)
        vkGetDeviceProcAddr(device, "vkGetAndroidHardwareBufferPropertiesANDROID");
    if (!get_properties) goto cleanup;

    AHardwareBuffer_Desc desc = {
        .width = SIZE, .height = SIZE, .layers = 1,
        .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
        .usage = ahb_usage.androidHardwareBufferUsage | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE
    };
    if (AHardwareBuffer_allocate(&desc, &buffer) != 0 || !buffer) goto cleanup;
    AHardwareBuffer_Desc actual = {0};
    AHardwareBuffer_describe(buffer, &actual);
    if (actual.width != SIZE || actual.height != SIZE || actual.layers != 1
            || actual.format != desc.format) goto cleanup;
    VkAndroidHardwareBufferFormatPropertiesANDROID buffer_format = {
        .sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID
    };
    VkAndroidHardwareBufferPropertiesANDROID buffer_props = {
        .sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID,
        .pNext = &buffer_format
    };
    vr = get_properties(device, buffer, &buffer_props);
    if (vr != VK_SUCCESS) goto cleanup;
    if (buffer_format.format != VK_FORMAT_R8G8B8A8_UNORM
            || !(buffer_format.formatFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT)
            || !buffer_props.allocationSize || !buffer_props.memoryTypeBits) {
        status = PROBE_UNSUPPORTED;
        goto cleanup;
    }
    VkPhysicalDeviceMemoryProperties mem_props;
    vkGetPhysicalDeviceMemoryProperties(physical, &mem_props);
    uint32_t flags[VK_MAX_MEMORY_TYPES] = {0};
    if (mem_props.memoryTypeCount > VK_MAX_MEMORY_TYPES) goto cleanup;
    for (uint32_t i = 0; i < mem_props.memoryTypeCount; ++i)
        flags[i] = mem_props.memoryTypes[i].propertyFlags;
    int type = motionfg_memory_type(buffer_props.memoryTypeBits, mem_props.memoryTypeCount,
            flags, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (type < 0) goto cleanup;
    VkExternalMemoryImageCreateInfo external_image = {
        .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO, .handleTypes = HANDLE_TYPE
    };
    VkImageCreateInfo image_info = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, .pNext = &external_image,
        .imageType = VK_IMAGE_TYPE_2D, .format = buffer_format.format,
        .extent = {SIZE, SIZE, 1}, .mipLevels = 1, .arrayLayers = 1,
        .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL,
        .usage = VK_IMAGE_USAGE_SAMPLED_BIT, .sharingMode = VK_SHARING_MODE_EXCLUSIVE,
        .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED
    };
    vr = vkCreateImage(device, &image_info, NULL, &image);
    if (vr != VK_SUCCESS) goto cleanup;

    /* AHB import requires dedicated image allocation. Use AHB's allocation
     * size and memoryTypeBits, not an unbound image requirements query. */
    VkMemoryDedicatedAllocateInfo dedicated = {
        .sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO, .image = image
    };
    VkImportAndroidHardwareBufferInfoANDROID import_info = {
        .sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID,
        .pNext = &dedicated, .buffer = buffer
    };
    VkMemoryAllocateInfo alloc = {
        .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .pNext = &import_info,
        .allocationSize = buffer_props.allocationSize, .memoryTypeIndex = (uint32_t)type
    };
    vr = vkAllocateMemory(device, &alloc, NULL, &memory);
    if (vr != VK_SUCCESS) goto cleanup;
    vr = vkBindImageMemory(device, image, memory, 0);
    if (vr != VK_SUCCESS) goto cleanup;
    printf("MOTIONFG_VULKAN_AHB: IMPORT_BOUND device=%s size=64x64 memory_type=%d bytes=%llu scope=import-only\n",
           device_props.deviceName, type, (unsigned long long)buffer_props.allocationSize);
    status = PROBE_OK;

cleanup:
    /* No work was submitted to any queue. Destroy image before its memory,
     * retain the original AHB reference until the imported memory is freed. */
    if (image != VK_NULL_HANDLE) vkDestroyImage(device, image, NULL);
    if (memory != VK_NULL_HANDLE) vkFreeMemory(device, memory, NULL);
    if (buffer) AHardwareBuffer_release(buffer);
    if (device != VK_NULL_HANDLE) vkDestroyDevice(device, NULL);
    if (status == PROBE_FAILURE)
        fprintf(stderr, "MOTIONFG_VULKAN_AHB: FAIL device=%s last_vk_result=%d\n",
                device_props.deviceName, (int)vr);
    return status;
}

int main(void) {
    uint32_t version = 0;
    PFN_vkEnumerateInstanceVersion enumerate_version = (PFN_vkEnumerateInstanceVersion)
        vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion");
    if (!enumerate_version || enumerate_version(&version) != VK_SUCCESS
            || version < VK_API_VERSION_1_1) return PROBE_UNSUPPORTED;
    VkApplicationInfo app = {
        .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName = "MotionFG AHB research", .apiVersion = VK_API_VERSION_1_1
    };
    VkInstanceCreateInfo info = {
        .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app
    };
    VkInstance instance = VK_NULL_HANDLE;
    VkResult vr = vkCreateInstance(&info, NULL, &instance);
    if (vr != VK_SUCCESS) return PROBE_FAILURE;
    uint32_t count = 0;
    int result = PROBE_UNSUPPORTED;
    vr = vkEnumeratePhysicalDevices(instance, &count, NULL);
    if (vr != VK_SUCCESS || count > 64) result = PROBE_FAILURE;
    else if (count != 0) {
        VkPhysicalDevice devices[64];
        vr = vkEnumeratePhysicalDevices(instance, &count, devices);
        if (vr != VK_SUCCESS) result = PROBE_FAILURE;
        else for (uint32_t i = 0; i < count; ++i) {
            int status = import_one(devices[i]);
            if (status == PROBE_OK) { result = PROBE_OK; break; }
            if (status == PROBE_FAILURE) result = PROBE_FAILURE;
        }
    }
    vkDestroyInstance(instance, NULL);
    if (result == PROBE_UNSUPPORTED) puts("MOTIONFG_VULKAN_AHB: UNSUPPORTED");
    return result;
}
