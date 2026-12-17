package com.xiaozhi.ai.utils;

import lombok.extern.slf4j.Slf4j;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * sherpa-onnx 原生库预加载。
 * <p>
 * sherpa-onnx 的 JNI 动态库依赖同目录的 onnxruntime，但 Windows 解析依赖时先查 java.exe 所在目录与
 * System32，项目 lib 目录排在最后。Windows 11 24H2 起 System32 自带 Windows ML 的 onnxruntime
 * （1.17.x，只提供到 C API 17），一旦被绑上，按 ORT 1.23 编译的 JNI 取 API 表会拿到空指针，直接
 * EXCEPTION_ACCESS_VIOLATION 崩掉 JVM，Java 侧的 try/catch 兜不住。
 * <p>
 * 因此在创建 OfflineRecognizer / OfflineTts 之前，先用绝对路径把 lib 目录下配套的 onnxruntime
 * 载入进程：Windows 加载器解析同名依赖时会复用已加载的模块，JNI 就绑到这一份而不是系统目录里的旧版本。
 */
@Slf4j
public final class SherpaNativeLoader {

    private static final AtomicBoolean ATTEMPTED = new AtomicBoolean();

    private SherpaNativeLoader() {
    }

    /**
     * 预加载 nativeLibDir 下的 onnxruntime，进程内只做一次，可并发调用。
     * 仅 Windows 存在依赖被系统目录抢占的问题；文件缺失或加载失败只告警，交回 sherpa 自身的加载流程，
     * 不让原生库问题阻断服务初始化。
     */
    public static void preloadOnnxRuntime(Path nativeLibDir) {
        if (ATTEMPTED.get()) {
            return;
        }
        synchronized (SherpaNativeLoader.class) {
            if (ATTEMPTED.get()) {
                return;
            }
            // 先置位再加载：后到的线程在锁上等加载结束，避免抢在预加载前就去建 JNI 对象
            ATTEMPTED.set(true);
            if (!isWindows()) {
                // Linux/macOS 由 RPATH / @loader_path 解析同目录依赖，不会被系统库顶掉
                return;
            }
            Path lib = nativeLibDir.resolve(System.mapLibraryName("onnxruntime"));
            if (!Files.isRegularFile(lib)) {
                log.warn("未找到 onnxruntime 原生库，跳过预加载: {}", lib);
                return;
            }
            try {
                System.load(lib.toString());
                log.info("sherpa-onnx 预加载 onnxruntime: {}", lib);
            } catch (UnsatisfiedLinkError e) {
                log.warn("onnxruntime 预加载失败，回退 sherpa 默认加载: {}", lib, e);
            }
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }
}
