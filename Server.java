import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Server {

    static class Product {
        long id;
        String name, category, farmer, phone;
        BigDecimal price;
        int marketId;
    }

    static final int PORT = Integer.parseInt(
    System.getenv().getOrDefault("PORT", "3000")
);
    static final Path DB_FILE = Path.of("data.txt");
    static final Path INDEX_FILE = Path.of("public", "index.html");

    static final String[][] MARKETS = {
        {"1", "Green Valley Market", "North Ward", "Sat, Sun", "6 AM - 12 PM"},
        {"2", "Riverside Farmers Hub", "Riverside", "Wed, Sat", "7 AM - 1 PM"},
        {"3", "Town Square Weekly", "Central", "Fri", "4 PM - 8 PM"}
    };

    static final List<Product> products = new ArrayList<>();

    // ---------- main ----------
    public static void main(String[] args) throws IOException {
        loadData();

        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);

        server.createContext("/", ex -> {
            try {
                String path = ex.getRequestURI().getPath();
                if (path.equals("/") || path.equals("/index.html")) {
                    send(ex, 200, "text/html", Files.readString(INDEX_FILE));
                } else {
                    send(ex, 404, "text/plain", "Not found");
                }
            } catch (Exception e) {
                send(ex, 500, "text/plain", "Could not read public/index.html");
            }
        });

        server.createContext("/api/markets", ex -> {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < MARKETS.length; i++) {
                String[] m = MARKETS[i];
                if (i > 0) sb.append(",");
                sb.append("{\"id\":").append(m[0])
                  .append(",\"name\":\"").append(json(m[1]))
                  .append("\",\"area\":\"").append(json(m[2]))
                  .append("\",\"days\":\"").append(json(m[3]))
                  .append("\",\"time\":\"").append(json(m[4])).append("\"}");
            }
            sb.append("]");
            send(ex, 200, "application/json", sb.toString());
        });

        server.createContext("/api/products", ex -> {
            try {
                handleProducts(ex);
            } catch (Exception e) {
                e.printStackTrace();
                send(ex, 500, "application/json", "{\"error\":\"Server error\"}");
            }
        });

        server.start();
        System.out.println("Server running at http://localhost:" + PORT);
    }

    // ---------- products API ----------
    static void handleProducts(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();

        if (method.equals("GET")) {
            Map<String, String> query = parseForm(ex.getRequestURI().getRawQuery());
            String search = query.getOrDefault("search", "").toLowerCase();
            send(ex, 200, "application/json", productsJson(search));

        } else if (method.equals("POST")) {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> f = parseForm(body);

            String name = clean(f.get("name"));
            String category = clean(f.get("category"));
            String farmer = clean(f.get("farmer"));
            String phone = clean(f.get("phone"));
            String priceText = clean(f.get("price"));
            String marketText = clean(f.get("marketId"));

            if (name.isEmpty() || category.isEmpty() || farmer.isEmpty() || phone.isEmpty()
                    || priceText.isEmpty() || marketText.isEmpty()) {
                send(ex, 400, "application/json", "{\"error\":\"All fields are required\"}");
                return;
            }

            BigDecimal price;
            int marketId;
            try {
                price = new BigDecimal(priceText);
                marketId = Integer.parseInt(marketText);
            } catch (NumberFormatException e) {
                send(ex, 400, "application/json", "{\"error\":\"Price must be a number\"}");
                return;
            }
            if (price.signum() <= 0) {
                send(ex, 400, "application/json", "{\"error\":\"Price must be a positive number\"}");
                return;
            }
            if (!phone.matches("[0-9]{10}")) {
                send(ex, 400, "application/json", "{\"error\":\"Phone must be 10 digits\"}");
                return;
            }

            Product p = new Product();
            p.id = System.currentTimeMillis();
            p.name = name;
            p.category = category;
            p.farmer = farmer;
            p.phone = phone;
            p.price = price;
            p.marketId = marketId;

            synchronized (products) {
                products.add(p);
                saveData();
            }
            send(ex, 201, "application/json", "{\"message\":\"Added\"}");

        } else if (method.equals("DELETE")) {
            String idText = path.substring(path.lastIndexOf('/') + 1);
            try {
                long id = Long.parseLong(idText);
                synchronized (products) {
                    products.removeIf(p -> p.id == id);
                    saveData();
                }
                send(ex, 200, "application/json", "{\"message\":\"Deleted\"}");
            } catch (NumberFormatException e) {
                send(ex, 400, "application/json", "{\"error\":\"Invalid id\"}");
            }

        } else {
            send(ex, 405, "application/json", "{\"error\":\"Method not allowed\"}");
        }
    }

    static String productsJson(String search) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        synchronized (products) {
            for (Product p : products) {
                if (!search.isEmpty() && !p.name.toLowerCase().contains(search)) continue;
                if (!first) sb.append(",");
                first = false;
                sb.append("{\"id\":").append(p.id)
                  .append(",\"name\":\"").append(json(p.name))
                  .append("\",\"category\":\"").append(json(p.category))
                  .append("\",\"price\":").append(p.price.stripTrailingZeros().toPlainString())
                  .append(",\"farmer\":\"").append(json(p.farmer))
                  .append("\",\"phone\":\"").append(json(p.phone))
                  .append("\",\"marketId\":").append(p.marketId).append("}");
            }
        }
        return sb.append("]").toString();
    }

    // ---------- simple file database (tab-separated lines) ----------
    static void loadData() throws IOException {
        if (!Files.exists(DB_FILE)) {
            addSample(1, "Tomatoes", "Vegetables", "30", "Ravi Kumar", "9000000001", 1);
            addSample(2, "Bananas", "Fruits", "45", "Suresh Gowda", "9000000003", 2);
            addSample(3, "Millets", "Grains", "65", "Mahesh Patil", "9000000005", 3);
            saveData();
            return;
        }
        for (String line : Files.readAllLines(DB_FILE, StandardCharsets.UTF_8)) {
            String[] a = line.split("\t");
            if (a.length < 7) continue;
            addSample(Long.parseLong(a[0]), a[1], a[2], a[3], a[4], a[5], Integer.parseInt(a[6]));
        }
    }

    static void addSample(long id, String name, String cat, String price, String farmer, String phone, int market) {
        Product p = new Product();
        p.id = id; p.name = name; p.category = cat; p.price = new BigDecimal(price);
        p.farmer = farmer; p.phone = phone; p.marketId = market;
        products.add(p);
    }

    static void saveData() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Product p : products) {
            sb.append(p.id).append("\t").append(p.name).append("\t").append(p.category).append("\t")
              .append(p.price.toPlainString()).append("\t").append(p.farmer).append("\t")
              .append(p.phone).append("\t").append(p.marketId).append("\n");
        }
        Files.writeString(DB_FILE, sb.toString(), StandardCharsets.UTF_8);
    }

    // ---------- helpers ----------
    static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\t\\r\\n]", " ").trim();
    }

    static Map<String, String> parseForm(String text) {
        Map<String, String> map = new HashMap<>();
        if (text == null || text.isEmpty()) return map;
        for (String pair : text.split("&")) {
            String[] kv = pair.split("=", 2);
            String key = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            String value = kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
            map.put(key, value);
        }
        return map;
    }

    static String json(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
