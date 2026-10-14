package com.photo.service;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 安装版由主程序托管 CLIP 启停；便携版由 start.bat 负责，这里不会被调用。
 */
public final class ClipProcessManager {

    private ClipProcessManager() {
    }

    private static Process process;

    /**
     * CLIP 未就绪则拉起便携 Python，并把实际端口写回 clip.service-url。
     */
    public static void startIfNeeded(Path clipDir, Path dataDir) {
        if (clipDir == null || !Files.isDirectory(clipDir)) {
            return;
        }
        if (isHealthy(8000)) {
            System.out.println("[CLIP] 检测到已有 CLIP 服务，直接复用 8000 端口。");
            return;
        }
        if (isPortInUse(8000)) {
            // 启动脚本已把它拉起来，只是模型还在加载；再起副本会另占端口并抢同一份模型
            System.setProperty("clip.service-url", "http://127.0.0.1:8000");
            System.out.println("[CLIP] 8000 已被占用，等它加载完成，不再重复启动。");
            return;
        }

        Path python = clipDir.resolve("runtime").resolve("python").resolve("python.exe");
        if (!Files.isRegularFile(python)) {
            System.out.println("[CLIP] 未找到便携 Python，跳过自启动：" + python);
            return;
        }

        int port = findFreePort(8000);
        System.setProperty("clip.service-url", "http://127.0.0.1:" + port);

        // 必须经由 clip\run.bat 启动：直接在 Java 里拉起 python 时，继承的环境会让
        // torch 加载到冲突的原生 DLL（c10.dll, WinError 1114），命令行环境正常。
        Path runBat = clipDir.resolve("run.bat");
        List<String> cmd = new ArrayList<>();
        if (Files.isRegularFile(runBat)) {
            cmd.add("cmd.exe");
            cmd.add("/c");
            cmd.add(runBat.toString());
        } else {
            cmd.add(python.toString());
            cmd.add("-s");
            cmd.add("-m");
            cmd.add("uvicorn");
            cmd.add("main:app");
            cmd.add("--host");
            cmd.add("127.0.0.1");
            cmd.add("--port");
            cmd.add(String.valueOf(port));
        }

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(clipDir.toFile());
        // 只用随包依赖，避免加载用户机器上全局安装的 Python 包造成 DLL 冲突
        pb.environment().put("PYTHONNOUSERSITE", "1");
        pb.environment().put("CLIP_PORT", String.valueOf(port));
        pb.environment().remove("PYTHONHOME");
        pb.environment().remove("PYTHONPATH");
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        // 继承的 PATH 可能含 JDK 等目录里的同名 DLL，torch 加载 c10.dll 会撞版本（WinError 1114），
        // 这里重置为系统默认
        String sysRoot = System.getenv("SystemRoot");
        if (sysRoot == null || sysRoot.isBlank()) {
            sysRoot = "C:\\Windows";
        }
        pb.environment().put("PATH", sysRoot + "\\System32;" + sysRoot + "\\System32\\Wbem;" + sysRoot);
        if (pb.environment().get("CLIP_THREADS") == null) {
            pb.environment().put("CLIP_THREADS", "4");
        }
        pb.redirectErrorStream(true);

        try {
            Files.createDirectories(dataDir);
            // run.bat 自己会把输出写到 clip\run.log，这里只兜底记录启动异常
            if (!Files.isRegularFile(runBat)) {
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(dataDir.resolve("clip.log").toFile()));
            }
            process = pb.start();
        } catch (IOException e) {
            System.out.println("[CLIP] 启动失败：" + e.getMessage());
            return;
        }

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (process != null && process.isAlive()) {
                process.destroy();
            }
        }));

        System.out.println("[CLIP] 已启动，端口 " + port + "，模型加载需要一点时间。");
    }

    public static boolean isHealthy(int port) {
        try {
            HttpURLConnection conn = (HttpURLConnection)
                    URI.create("http://127.0.0.1:" + port + "/health").toURL().openConnection();
            conn.setConnectTimeout(1000);
            conn.setReadTimeout(1500);
            int code = conn.getResponseCode();
            conn.disconnect();
            return code == 200;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isPortInUse(int port) {
        try (ServerSocket ignored = new ServerSocket(port)) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static int findFreePort(int start) {
        for (int port = start; port < start + 20; port++) {
            try (ServerSocket socket = new ServerSocket(port)) {
                return port;
            } catch (IOException ignored) {
                // 端口被占用，试下一个
            }
        }
        return start;
    }
}
