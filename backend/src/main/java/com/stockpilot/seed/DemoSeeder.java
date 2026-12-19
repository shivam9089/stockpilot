package com.stockpilot.seed;

import com.stockpilot.auth.AuthDtos.RegisterRequest;
import com.stockpilot.auth.AuthService;
import com.stockpilot.catalog.CatalogDtos.CategoryRequest;
import com.stockpilot.catalog.CatalogDtos.CreateProductRequest;
import com.stockpilot.catalog.CatalogDtos.CreateSupplierRequest;
import com.stockpilot.catalog.CatalogDtos.ProductDetail;
import com.stockpilot.catalog.CatalogDtos.VariantRequest;
import com.stockpilot.catalog.CatalogDtos.VariantResponse;
import com.stockpilot.catalog.CategoryService;
import com.stockpilot.catalog.ProductService;
import com.stockpilot.catalog.SupplierService;
import com.stockpilot.common.security.AuthUser;
import com.stockpilot.common.tenancy.TenantContext;
import com.stockpilot.common.tenancy.TenantTx;
import com.stockpilot.inventory.AdjustmentReason;
import com.stockpilot.inventory.AdjustmentService;
import com.stockpilot.inventory.InventoryDtos.AdjustmentLine;
import com.stockpilot.inventory.InventoryDtos.AdjustmentRequest;
import com.stockpilot.store.Store;
import com.stockpilot.store.StoreDtos.CreateStoreRequest;
import com.stockpilot.store.StoreRepository;
import com.stockpilot.store.StoreService;
import com.stockpilot.store.StoreType;
import com.stockpilot.user.AppUser;
import com.stockpilot.user.Role;
import com.stockpilot.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Builds a realistic demo chain through the real services (same validation and ledger postings
 * as the API): 3 stores, staff, ~12 categories, suppliers, N products × 1-4 pack sizes, and
 * opening stock in batches with a spread of expiries (some expired, some about to, some low).
 * Deterministic (fixed random seed), so screenshots and benchmarks are repeatable.
 */
@Component
public class DemoSeeder {

    public static final String OWNER_EMAIL = "owner@stockpilot.demo";
    public static final String MANAGER_EMAIL = "manager@stockpilot.demo";
    public static final String CASHIER_EMAIL = "cashier@stockpilot.demo";

    public record Result(long orgId, int products, int variants, int movements, long millis) {}

    private static final Logger log = LoggerFactory.getLogger(DemoSeeder.class);

    private static final Map<String, String[]> CATALOG = Map.ofEntries(
            Map.entry("Pain Relief", new String[] {"Paracetamol 500mg Tablets", "Ibuprofen 400mg Tablets", "Diclofenac Gel", "Aceclofenac 100mg Tablets", "Pain Relief Spray"}),
            Map.entry("Cold & Flu", new String[] {"Cetirizine 10mg Tablets", "Cough Syrup", "Nasal Decongestant Drops", "Steam Inhalation Capsules", "Throat Lozenges"}),
            Map.entry("Vitamins", new String[] {"Vitamin C 500mg Chewable", "Vitamin D3 60K Capsules", "Multivitamin Tablets", "B-Complex Capsules", "Calcium + D3 Tablets", "Zinc Tablets"}),
            Map.entry("Diabetes Care", new String[] {"Glucometer Test Strips", "Metformin 500mg Tablets", "Lancets", "Sugar-Free Sweetener"}),
            Map.entry("Digestive", new String[] {"Antacid Gel", "ORS Sachet", "Probiotic Capsules", "Digestive Enzyme Syrup", "Isabgol Husk"}),
            Map.entry("Skin Care", new String[] {"Moisturising Lotion", "Sunscreen SPF 50", "Antifungal Cream", "Aloe Vera Gel", "Calamine Lotion"}),
            Map.entry("Baby Care", new String[] {"Baby Diapers", "Baby Wipes", "Baby Massage Oil", "Diaper Rash Cream", "Baby Shampoo"}),
            Map.entry("Personal Care", new String[] {"Hand Sanitizer", "Antiseptic Liquid", "Face Wash", "Shampoo", "Deodorant"}),
            Map.entry("Oral Care", new String[] {"Toothpaste", "Mouthwash", "Toothbrush Soft", "Sensitivity Toothpaste"}),
            Map.entry("First Aid", new String[] {"Adhesive Bandages", "Crepe Bandage", "Cotton Roll", "Surgical Tape", "Digital Thermometer"}),
            Map.entry("Ayurveda", new String[] {"Chyawanprash", "Ashwagandha Tablets", "Tulsi Drops", "Triphala Churna"}),
            Map.entry("Household", new String[] {"Mosquito Repellent", "Floor Cleaner", "Dish Wash Liquid", "Surface Disinfectant"}));

    private static final String[] BRANDS = {"Cipla", "Sun", "Himalaya", "Dabur", "Abbott", "Mankind", "Lupin", "Zydus",
            "Dr. Reddy's", "Glenmark", "Patanjali", "Johnson's", "Dettol", "Colgate", "Nivea", "Baidyanath"};
    private static final String[] PACKS = {"Strip of 10", "Strip of 15", "Pack of 30", "Bottle 100 ml", "Bottle 200 ml",
            "Tube 30 g", "Tube 50 g", "Pack of 1", "Jar 500 g", "Box of 50"};
    private static final String[] SUPPLIERS = {"Apollo Distributors", "MedPlus Wholesale", "Shree Ganesh Pharma Agencies",
            "Karnataka Medical Traders", "Lifeline Healthcare Supply", "Om Sai Enterprises", "Bharat FMCG Distributors",
            "Wellness Trading Co"};
    private static final List<String> NO_EXPIRY = List.of("First Aid", "Household", "Oral Care");

    private final AuthService auth;
    private final StoreService storeService;
    private final StoreRepository stores;
    private final UserRepository users;
    private final CategoryService categories;
    private final SupplierService suppliers;
    private final ProductService products;
    private final AdjustmentService adjustments;
    private final PasswordEncoder encoder;
    private final TenantTx tx;
    private final JdbcTemplate jdbc;

    public DemoSeeder(AuthService auth, StoreService storeService, StoreRepository stores, UserRepository users,
            CategoryService categories, SupplierService suppliers, ProductService products,
            AdjustmentService adjustments, PasswordEncoder encoder, TenantTx tx, JdbcTemplate jdbc) {
        this.auth = auth;
        this.storeService = storeService;
        this.stores = stores;
        this.users = users;
        this.categories = categories;
        this.suppliers = suppliers;
        this.products = products;
        this.adjustments = adjustments;
        this.encoder = encoder;
        this.tx = tx;
        this.jdbc = jdbc;
    }

    /** @return null if the demo org already exists and reset is false. */
    public Result seed(int productCount, boolean reset, String password) {
        long started = System.currentTimeMillis();
        Long existing = jdbc.query("select org_id from users where email = cast(? as citext)",
                rs -> rs.next() ? rs.getLong(1) : null, OWNER_EMAIL);
        if (existing != null) {
            if (!reset) {
                log.info("Demo org already exists (org {}). Pass --app.seed.reset=true to rebuild it.", existing);
                return null;
            }
            deleteOrg(existing);
        }

        var session = auth.register(new RegisterRequest("Demo Pharma Chain", "MG Road Outlet", "Ravi Sharma",
                OWNER_EMAIL, password), "seed");
        long orgId = session.body().user().organization().id();
        long ownerId = session.body().user().id();
        long main = session.body().user().stores().getFirst().id();

        TenantContext.set(orgId);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthUser(ownerId, orgId, Role.OWNER), null, List.of(new SimpleGrantedAuthority("ROLE_OWNER"))));
        try {
            long kora = storeService.create(new CreateStoreRequest("OUT-KR", "Koramangala Outlet", StoreType.OUTLET,
                    "80 Feet Road, Koramangala, Bengaluru", null)).id();
            long wh = storeService.create(new CreateStoreRequest("WH-01", "Central Warehouse", StoreType.WAREHOUSE,
                    "Peenya Industrial Area, Bengaluru", null)).id();
            addStaff(orgId, password, main, kora);

            Random rnd = new Random(42);
            Map<String, Long> categoryIds = new java.util.HashMap<>();
            CATALOG.keySet().stream().sorted().forEach(c -> categoryIds.put(c, categories.create(new CategoryRequest(c, null)).id()));
            List<Long> supplierIds = new ArrayList<>();
            for (int i = 0; i < SUPPLIERS.length; i++) {
                supplierIds.add(suppliers.create(new CreateSupplierRequest(SUPPLIERS[i], null, "+91 80 4" + (100_0000 + i * 7919),
                        "orders" + i + "@supplier.demo", "Bengaluru", 2 + rnd.nextInt(6))).id());
            }

            List<VariantResponse> allVariants = new ArrayList<>();
            List<Boolean> tracks = new ArrayList<>();
            List<String> categoryNames = CATALOG.keySet().stream().sorted().toList();
            for (int i = 0; i < productCount; i++) {
                String category = categoryNames.get(rnd.nextInt(categoryNames.size()));
                String[] bases = CATALOG.get(category);
                String brand = BRANDS[rnd.nextInt(BRANDS.length)];
                String name = brand + " " + bases[rnd.nextInt(bases.length)] + (i >= 60 ? " " + (char) ('A' + i % 26) + (i / 26) : "");
                boolean tracksExpiry = !NO_EXPIRY.contains(category);
                int variantCount = 1 + rnd.nextInt(4);
                List<VariantRequest> vs = new ArrayList<>();
                var packs = new HashSet<String>();
                for (int v = 0; v < variantCount; v++) {
                    String pack = PACKS[rnd.nextInt(PACKS.length)];
                    if (!packs.add(pack)) continue;
                    BigDecimal mrp = BigDecimal.valueOf(15 + rnd.nextInt(900));
                    BigDecimal sell = mrp.multiply(BigDecimal.valueOf(0.88 + rnd.nextDouble() * 0.12)).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal cost = sell.multiply(BigDecimal.valueOf(0.62 + rnd.nextDouble() * 0.12)).setScale(2, RoundingMode.HALF_UP);
                    String barcode = rnd.nextInt(10) < 8 ? "890" + String.format("%010d", (long) i * 10 + v) : null;
                    vs.add(new VariantRequest(String.format("SKU-%05d-%d", i, v), barcode, pack, mrp, sell, cost,
                            5 + rnd.nextInt(16), 20 + rnd.nextInt(80)));
                }
                ProductDetail p = products.create(new CreateProductRequest(name, brand, categoryIds.get(category),
                        supplierIds.get(rnd.nextInt(supplierIds.size())), String.valueOf(3000 + rnd.nextInt(6000)),
                        BigDecimal.valueOf(new int[] {5, 5, 12, 18}[rnd.nextInt(4)]), "PCS", tracksExpiry, vs));
                for (VariantResponse v : p.variants()) {
                    allVariants.add(v);
                    tracks.add(tracksExpiry);
                }
            }

            ZoneId zone = ZoneId.of("Asia/Kolkata");
            LocalDate today = LocalDate.now(zone);
            int movements = 0;
            for (long store : List.of(main, kora, wh)) {
                boolean warehouse = store == wh;
                // Up to 3 batches per variant; each posting carries one batch per variant (a variant may
                // appear once per posting), so batch k of every variant goes in posting round k.
                List<List<AdjustmentLine>> rounds = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
                for (int i = 0; i < allVariants.size(); i++) {
                    if (rnd.nextDouble() > (warehouse ? 0.95 : 0.85)) continue; // some items not stocked here
                    VariantResponse v = allVariants.get(i);
                    boolean low = rnd.nextDouble() < 0.08;
                    int batchCount = tracks.get(i) ? 1 + rnd.nextInt(3) : 1;
                    for (int k = 0; k < batchCount; k++) {
                        // Normal stock sits comfortably above the reorder level; ~8% are deliberately low.
                        int qty = low ? 1 + rnd.nextInt(Math.max(1, v.reorderLevel() / batchCount))
                                : (warehouse ? 50 + rnd.nextInt(350) : 2 * v.reorderLevel() + rnd.nextInt(60)) / batchCount + 1;
                        LocalDate expiry = tracks.get(i) ? today.plusDays(-25 + rnd.nextInt(560)) : null;
                        String batchNo = tracks.get(i) ? "B" + (24 + rnd.nextInt(3)) + String.format("%04d", rnd.nextInt(10_000)) + k : null;
                        rounds.get(k).add(new AdjustmentLine(v.id(), qty, null, batchNo, expiry, v.costPrice()));
                    }
                }
                for (List<AdjustmentLine> round : rounds) {
                    for (int from = 0; from < round.size(); from += 250) {
                        var chunk = round.subList(from, Math.min(round.size(), from + 250));
                        movements += adjustments.create(store, new AdjustmentRequest(AdjustmentReason.OPENING_STOCK,
                                "Opening stock (demo data)", chunk)).movements().size();
                    }
                }
                // A little day-to-day noise for the ledger: a few damaged items.
                for (int d = 0; d < 5; d++) {
                    VariantResponse v = allVariants.get(rnd.nextInt(allVariants.size()));
                    try {
                        movements += adjustments.create(store, new AdjustmentRequest(AdjustmentReason.DAMAGE,
                                "Damaged in handling", List.of(new AdjustmentLine(v.id(), -1, null, null, null, null))))
                                .movements().size();
                    } catch (RuntimeException notStockedHere) {
                        // fine: that item has no stock in this store
                    }
                }
            }
            Result r = new Result(orgId, productCount, allVariants.size(), movements, System.currentTimeMillis() - started);
            log.info("Demo data ready: {} products, {} variants, {} ledger rows in {} ms. Sign in as {} / {} / {}",
                    r.products(), r.variants(), r.movements(), r.millis(), OWNER_EMAIL, MANAGER_EMAIL, CASHIER_EMAIL);
            return r;
        } finally {
            SecurityContextHolder.clearContext();
            TenantContext.clear();
        }
    }

    private void addStaff(long orgId, String password, long main, long kora) {
        tx.as(orgId, () -> {
            Store mainStore = stores.getReferenceById(main);
            Store koraStore = stores.getReferenceById(kora);
            AppUser manager = new AppUser(orgId, MANAGER_EMAIL, encoder.encode(password), "Priya Nair", Role.MANAGER);
            manager.replaceStores(java.util.Set.of(mainStore, koraStore));
            AppUser cashier = new AppUser(orgId, CASHIER_EMAIL, encoder.encode(password), "Asha Verma", Role.CASHIER);
            cashier.replaceStores(java.util.Set.of(mainStore));
            users.saveAll(List.of(manager, cashier));
            return null;
        });
    }

    /** Audit tables have no FK to the org, so clear them first; everything else cascades. */
    private void deleteOrg(long orgId) {
        log.info("Deleting existing demo org {}", orgId);
        tx.rootRun(() -> {
            jdbc.update("delete from product_variants_aud where id in (select id from product_variants where org_id = ?)", orgId);
            jdbc.update("delete from products_aud where id in (select id from products where org_id = ?)", orgId);
            jdbc.update("delete from organizations where id = ?", orgId);
            jdbc.update("delete from revinfo where org_id = ?", orgId);
        });
    }
}
