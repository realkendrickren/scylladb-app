package com.example.scylladbapp;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.Random;

@RestController
@RequestMapping("/products")
public class ProductController {

    private final ProductDao productDao;
    private final Random random = new Random();

    private static final String[] NAMES = {"Laptop", "Keyboard", "Mouse", "Monitor", "Headphones", "Desk", "Chair", "Book", "Shirt", "Pants"};
    private static final String[] CATEGORIES = {"Electronics", "Office Supplies", "Peripherals", "Furniture", "Apparel", "Books"};

    @Autowired
    public ProductController(ProductDao productDao) {
        this.productDao = productDao;
    }

    @PostMapping
    public CompletableFuture<ResponseEntity<Product>> createProduct(@RequestBody Product product) {
        if (product.getId() == null) {
            product.setId(UUID.randomUUID());
        }
        return productDao.save(product)
                .thenApply(ResponseEntity::ok);
    }

    // New REST API to generate random data
    @PostMapping("/generate")
    public CompletableFuture<ResponseEntity<String>> generateRandomProducts(
            @RequestParam(defaultValue = "100") int count,
            @RequestParam(defaultValue = "1") int concurrency) {
        List<Product> products = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            products.add(createRandomProduct());
        }
        return productDao.saveAll(products, concurrency)
                .thenApply(v -> ResponseEntity.ok(count + " random products were successfully generated and saved."));
    }

    @DeleteMapping
    public CompletableFuture<ResponseEntity<String>> deleteAllProducts() {
        return productDao.deleteAll()
                .thenApply(v -> ResponseEntity.ok("All products have been deleted via TRUNCATE."));
    }

    private Product createRandomProduct() {
        return new Product(
                UUID.randomUUID(),
                NAMES[random.nextInt(NAMES.length)],
                CATEGORIES[random.nextInt(CATEGORIES.length)],
                Math.round(random.nextDouble() * 10000) / 100.0
        );
    }

    @GetMapping
    public CompletableFuture<ResponseEntity<List<Product>>> getAllProducts() {
        return productDao.findAll()
                .thenApply(ResponseEntity::ok);
    }

    @GetMapping("/count")
    public CompletableFuture<ResponseEntity<Map<String, Long>>> getTotalProductCount(
            @RequestParam(name = "timeout", required = false) Optional<Integer> timeoutSeconds) {
        return productDao.countAll(timeoutSeconds)
                .thenApply(count -> ResponseEntity.ok(Map.of("count", count)));
    }

    @GetMapping("/category/{category}")
    public CompletableFuture<ResponseEntity<List<Product>>> getProductsByCategory(@PathVariable String category) {
        return productDao.findByCategory(category)
                .thenApply(ResponseEntity::ok);
    }
}
