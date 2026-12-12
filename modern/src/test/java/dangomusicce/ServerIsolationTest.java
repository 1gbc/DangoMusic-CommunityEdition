package dangomusicce;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ServerIsolationTest {
    @Test
    void serverStateLoadsWithoutClientOrGraphicsClasses() throws Exception {
        URL[] paths = Arrays.stream(System.getProperty("dangomusicce.testClasspath").split(
                java.util.regex.Pattern.quote(java.io.File.pathSeparator)))
            .map(path -> {
                try {
                    return Path.of(path).toUri().toURL();
                } catch (java.net.MalformedURLException error) {
                    throw new IllegalArgumentException(error);
                }
            }).toArray(URL[]::new);
        try (URLClassLoader isolated = new URLClassLoader(paths, ClassLoader.getPlatformClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("net.minecraft.client.") || name.startsWith("com.mojang.blaze3d.") ||
                        name.startsWith("org.lwjgl.")) {
                    throw new ClassNotFoundException("Client class forbidden in server check: " + name);
                }
                return super.loadClass(name, resolve);
            }
        }) {
            // Channel construction needs an actual Forge launch with event transformers.
            // This check verifies class dependencies and server state.
            Class<?> network = Class.forName("dangomusicce.network.NetworkBootstrap", false, isolated);
            assertTrue(network.getDeclaredMethods().length > 0);
            Class<?> config = Class.forName("dangomusicce.network.ServerConfig", true, isolated);
            assertNotNull(config.getField("SPEC").get(null));
            Class<?> server = Class.forName("dangomusicce.network.NearbyServer", true, isolated);
            server.getMethod("reset").invoke(server.getField("INSTANCE").get(null));
            Class<?> lifecycle = Class.forName("dangomusicce.network.ServerBootstrap", true, isolated);
            assertTrue(lifecycle.getDeclaredMethods().length >= 5);
        }
    }
}
