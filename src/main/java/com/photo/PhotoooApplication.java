package com.photo;

import com.photo.service.ClipProcessManager;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;

@SpringBootApplication
@EnableScheduling
@MapperScan("com.photo.mapper")
public class PhotoooApplication {

    /** 可用 -Dphoto.data-dir 或环境变量 PHOTOOO_DATA_DIR 覆盖 */
    public static final String DATA_DIR_KEY = "photo.data-dir";

    public static void main(String[] args) {
        Path appDir = detectAppDir();
        boolean installed = Boolean.getBoolean("photo.installed");

        // 数据目录必须在数据源初始化之前创建，否则 SQLite 无法建库
        String dataDir = resolveDataDir(installed);
        System.setProperty(DATA_DIR_KEY, dataDir);
        new File(dataDir).mkdirs();

        // 安装版没有 start.bat 重定向输出，日志直接写文件
        if (installed) {
            System.setProperty("logging.file.name", Paths.get(dataDir, "app.log").toString());
        }

        // 安装版由主程序拉起 CLIP；便携版由 start.bat 启动，此处不生效
        if (Boolean.getBoolean("clip.auto-start") && appDir != null) {
            ClipProcessManager.startIfNeeded(appDir.resolve("clip"), Paths.get(dataDir));
        }

        int port = findAvailablePort(8080);
        System.setProperty("server.port", String.valueOf(port));

        ConfigurableApplicationContext context = SpringApplication.run(PhotoooApplication.class, args);

        // 命令行 --server.port 优先级高于这里的默认值
        String actualPort = context.getEnvironment().getProperty("local.server.port", String.valueOf(port));
        System.out.println("========================================");
        System.out.println("  启动成功！访问地址：http://localhost:" + actualPort);
        System.out.println("  数据目录：" + new File(dataDir).getAbsolutePath());
        System.out.println("========================================");

        if (Boolean.getBoolean("photo.open-browser")) {
            openBrowser(actualPort);
        }
    }

    /**
     * 程序所在目录（含 jar 与 clip），拿不到返回 null，调用方按便携模式处理。
     * jpackage 安装版的 java.exe 在 &lt;安装根&gt;\runtime\bin，要反推 &lt;安装根&gt;\app。
     */
    private static Path detectAppDir() {
        String prop = System.getProperty("photo.app-dir");
        if (prop != null && !prop.isBlank()) {
            Path p = Paths.get(prop);
            if (java.nio.file.Files.isDirectory(p)) {
                return p;
            }
        }

        String cmd = ProcessHandle.current().info().command().orElse("");
        String lower = cmd.toLowerCase();
        if (lower.endsWith("java.exe") || lower.endsWith("javaw.exe")) {
            Path bin = Paths.get(cmd).getParent();
            if (bin != null && bin.getParent() != null && bin.getParent().getParent() != null) {
                Path app = bin.getParent().getParent().resolve("app");
                if (java.nio.file.Files.isDirectory(app)) {
                    return app;
                }
            }
        } else if (!cmd.isBlank()) {
            // jpackage 启动器：当前进程就是 <安装根>\MemTrace.exe
            Path exeDir = Paths.get(cmd).getParent();
            if (exeDir != null) {
                Path app = exeDir.resolve("app");
                if (java.nio.file.Files.isDirectory(app)) {
                    return app;
                }
            }
        }

        try {
            File jar = new File(PhotoooApplication.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            File parent = jar.getParentFile();
            return parent == null ? null : parent.toPath();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 优先级：-Dphoto.data-dir > 环境变量 > 安装版（%LOCALAPPDATA%\MemTrace\data）> ./data
     * 安装版不放安装目录：装在 Program Files 时普通用户没有写权限。
     */
    private static String resolveDataDir(boolean installed) {
        String prop = System.getProperty(DATA_DIR_KEY);
        if (prop != null && !prop.isBlank()) {
            return prop;
        }
        String env = System.getenv("PHOTOOO_DATA_DIR");
        if (env != null && !env.isBlank()) {
            return env;
        }
        if (installed) {
            String localAppData = System.getenv("LOCALAPPDATA");
            Path base = (localAppData != null && !localAppData.isBlank())
                    ? Paths.get(localAppData)
                    : Paths.get(System.getProperty("user.home"), "AppData", "Local");
            return base.resolve("MemTrace").resolve("data").toString();
        }
        return "./data";
    }

    private static void openBrowser(String port) {
        String url = "http://127.0.0.1:" + port + "/";
        try {
            java.awt.Desktop.getDesktop().browse(new URI(url));
        } catch (Exception e) {
            System.out.println("请手动打开浏览器访问：" + url);
        }
    }

    private static int findAvailablePort(int startPort) {
        for (int port = startPort; port < startPort + 100; port++) {
            try (ServerSocket socket = new ServerSocket(port)) {
                return port;
            } catch (IOException ignored) {
                // 端口被占用，试下一个
            }
        }
        throw new RuntimeException("从 " + startPort + " 开始找不到可用端口");
    }
}
