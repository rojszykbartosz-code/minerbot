package pl.minerbot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Block;
import net.minecraft.item.Item;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

public class Cfg {
    public static final int[] PALETTE = {0x8B5CF6, 0x3B82F6, 0x22D3EE, 0x14B8A6, 0x22C55E, 0x84CC16,
            0xEAB308, 0xF97316, 0xEF4444, 0xEC4899, 0xF5F5F5, 0x9CA3AF};

    public Set<String> ores = new HashSet<>(Set.of("IRON", "DIAMOND"));
    // priorytet rud w % (100 = najchętniej); liczy się razem z odległością: im bliżej i im wyższy %, tym lepiej
    public Map<String, Integer> priority = new HashMap<>(Map.of("IRON", 30, "COAL", 10, "COPPER", 20,
            "DIAMOND", 100, "REDSTONE", 70, "LAPIS", 50, "QUARTZ", 50));
    public String recipient = "";
    public int giftMinutes = 5;
    public int sellSeconds = 90;

    public int tracerMode = 2;      // 0 = OFF, 1 = linia+ramka do celu, 2 = pełny (ramki rud i dropów + linie)
    public int tracerLines = 5;     // ile dodatkowych linii do najbliższych rud (tryb pełny)
    public int oreRange = 16;       // zasięg szukania rud przez bota (w kratkach, 6-32)

    public boolean autoEat = true, kosz = false, dropTrash = true, autoLogout = true, playerLogout = true;
    public int[] binds = {-1, -1, -1, -1, -1};

    // wylog gdy obcy gracz jest w zasięgu (w kratkach) + lista friendów
    public int playerRange = 30;
    public List<String> friends = new ArrayList<>();

    public int guiColor = 0, hudColor = 0;
    public float guiScale = 1f, guiOpacity = 0.95f, hudScale = 1f, hudOpacity = 0.85f;

    // === KOMENDY SERWERA - ZMIEŃ POD SWÓJ SERWER (plik config/minerbot.json) ===
    public String sellCommand = "sklep";            // otwiera GUI sklepu; puste = nie sprzedawaj
    // Sprzedaż w 3 krokach: /sklep -> KOMPAS -> CZERWONA WEŁNA -> RUDY, które bot skopał
    public List<String> sellMenuItems = new ArrayList<>(List.of("minecraft:compass"));   // krok 1
    public String sellMenuName = "";                // opcjonalnie: fragment nazwy kompasu
    public List<String> sellRedItems = new ArrayList<>(List.of("minecraft:red_wool"));   // krok 2
    public String sellRedName = "";                 // opcjonalnie: fragment nazwy czerwonej wełny (np. "sprzed")
    public int sellStepTimeout = 60;                // ile ticków czekać na kolejne okno (20 = 1 s)
    public int sellOreClicks = 1;                   // ile razy kliknąć każdą rudę w ostatnim oknie
    public String checkCommand = "czek {amount}";   // puste = nie wypłacaj czeku
    public String giftCommand = "gift";             // "gift" lub "mail"; {player} podstawia nick, jeśli jest w komendzie
    public boolean giftNickInSign = true;           // nick wpisywany w oknie tabliczki po komendzie
    public int giftSignLine = 0;                    // w której linii tabliczki wpisać nick (0 = pierwsza)
    public String checkKeyword = "czek";            // fragment nazwy przedmiotu-czeku
    public double minGift = 1000;                   // minimalna wartość czeku ($)
    public double checkReserve = 100;               // tyle $ zawsze zostaje na koncie (czek = saldo - rezerwa)
    public int checkRound = 10;                     // kwota czeku zaokrąglana w dół do wielokrotności (1 = bez)

    public TreeMap<String, Double> earnings = new TreeMap<>();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("minerbot.json");
    }

    public static Cfg load() {
        try {
            if (Files.exists(path())) {
                Cfg c = GSON.fromJson(Files.readString(path()), Cfg.class);
                if (c != null) {
                    int[] nb = {-1, -1, -1, -1, -1};
                    if (c.binds != null) System.arraycopy(c.binds, 0, nb, 0, Math.min(c.binds.length, 5));
                    c.binds = nb;
                    if (c.friends == null) c.friends = new ArrayList<>();
                    if (c.sellMenuItems == null || c.sellMenuItems.isEmpty()) c.sellMenuItems = new ArrayList<>(List.of("minecraft:compass"));
                    if (c.sellRedItems == null || c.sellRedItems.isEmpty()) c.sellRedItems = new ArrayList<>(List.of("minecraft:red_wool"));
                    if (c.sellStepTimeout < 20) c.sellStepTimeout = 60;
                    if (c.oreRange < 6 || c.oreRange > 32) c.oreRange = 16;
                    if (c.checkReserve < 0) c.checkReserve = 100;
                    if (c.checkRound < 1) c.checkRound = 1;
                    if (c.tracerMode < 0 || c.tracerMode > 2) c.tracerMode = 2;
                    if (c.tracerLines < 0 || c.tracerLines > 15) c.tracerLines = 5;
                    if (c.sellOreClicks < 1) c.sellOreClicks = 1;
                    if (c.ores == null) c.ores = new HashSet<>();
                    if (c.priority == null) c.priority = new HashMap<>();
                    for (Ores o : Ores.values()) c.priority.putIfAbsent(o.name(), 50);
                    if (c.earnings == null) c.earnings = new TreeMap<>();
                    return c;
                }
            }
        } catch (Exception ignored) {
        }
        Cfg c = new Cfg();
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.writeString(path(), GSON.toJson(this));
        } catch (Exception ignored) {
        }
    }

    public Set<Block> oreBlocks() {
        Set<Block> set = new HashSet<>();
        for (Ores o : Ores.values()) {
            if (ores.contains(o.name())) set.addAll(Arrays.asList(o.blocks));
        }
        return set;
    }

    public int prio(String key) {
        return Math.max(1, Math.min(100, priority.getOrDefault(key, 50)));
    }

    /** Przedmioty (dropy) wybranych rud. */
    public Set<Item> oreItems() {
        Set<Item> set = new HashSet<>();
        for (Ores o : Ores.values()) {
            if (ores.contains(o.name())) set.addAll(Arrays.asList(o.items));
        }
        return set;
    }

    /** Wybrane rudy -> ich priorytet (%). */
    public Map<Block, Integer> oreWeights() {
        Map<Block, Integer> m = new HashMap<>();
        for (Ores o : Ores.values()) {
            if (!ores.contains(o.name())) continue;
            for (Block b : o.blocks) m.put(b, prio(o.name()));
        }
        return m;
    }

    public boolean mod(int i) {
        return switch (i) {
            case 0 -> autoEat;
            case 1 -> kosz;
            case 2 -> dropTrash;
            case 3 -> autoLogout;
            default -> playerLogout;
        };
    }

    public void setMod(int i, boolean v) {
        switch (i) {
            case 0 -> autoEat = v;
            case 1 -> kosz = v;
            case 2 -> dropTrash = v;
            case 3 -> autoLogout = v;
            default -> playerLogout = v;
        }
    }

    public boolean isFriend(String name) {
        for (String f : friends) if (f.equalsIgnoreCase(name)) return true;
        return false;
    }

    public static String today() {
        return LocalDate.now().toString();
    }

    public double todayEarned() {
        return earnings.getOrDefault(today(), 0.0);
    }

    public double totalEarned() {
        double t = 0;
        for (double v : earnings.values()) t += v;
        return t;
    }

    public static String money(double v) {
        return String.format("%,.0f$", v).replace(',', ' ');
    }
}
