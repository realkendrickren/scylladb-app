package com.example.scylladbapp;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.DefaultConsistencyLevel;
import com.datastax.oss.driver.api.core.ConsistencyLevel;
import com.datastax.oss.driver.api.core.cql.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;


import java.util.function.Function;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

@Component
public class ProductDao {

    private final CqlSession cqlSession;
    private final PreparedStatement insertProduct;
    private final PreparedStatement selectAllProducts;
    private final PreparedStatement selectByCategory;
    private final PreparedStatement countAllProducts;
    private final PreparedStatement truncateProductTable;
    private final int pageSize;
    private final ConsistencyLevel consistencyLevel;
    private final Duration countQueryTimeout;
    private final int batchSize;
    private final int maxInFlightBatchesPerPartition;

    public ProductDao(CqlSession cqlSession,
                      ScyllaDbConfig.DatabaseInitializer initializer, // Ensures schema is created before this DAO is initialized.
                      @Value("${scylladb.keyspace}") String keyspace,
                      @Value("${scylladb.query.page-size}") int pageSize,
                      @Value("${scylladb.query.consistency-level}") String consistencyLevelStr,
                      @Value("${scylladb.query.count-timeout}") int countTimeoutSeconds,
                      @Value("${scylladb.query.batch-size}") int batchSize,
                      @Value("${scylladb.query.max-in-flight-batches}") int maxInFlightBatchesPerPartition) {
        this.cqlSession = cqlSession;
        this.pageSize = pageSize;
        this.consistencyLevel = DefaultConsistencyLevel.valueOf(consistencyLevelStr.toUpperCase());
        this.countQueryTimeout = Duration.ofSeconds(countTimeoutSeconds);
        this.batchSize = batchSize;
        this.maxInFlightBatchesPerPartition = maxInFlightBatchesPerPartition;

        // Prepare statements once for performance. This is a major best practice.
        this.insertProduct = cqlSession.prepare(
                "INSERT INTO " + keyspace + ".product (id, name, category, price) VALUES (?, ?, ?, ?)");
        this.selectAllProducts = cqlSession.prepare(
                "SELECT id, name, category, price FROM " + keyspace + ".product");
        this.selectByCategory = cqlSession.prepare(
                "SELECT id, name, category, price FROM " + keyspace + ".product WHERE category = ?");
        if (countTimeoutSeconds > 0) {
            this.countAllProducts = cqlSession.prepare(
                "SELECT COUNT(*) FROM " + keyspace + ".product using timeout " + countTimeoutSeconds + "s");
        } else {
            this.countAllProducts = cqlSession.prepare(
                "SELECT COUNT(*) FROM " + keyspace + ".product");
        }
        this.truncateProductTable = cqlSession.prepare(
                "TRUNCATE TABLE " + keyspace + ".product");
    }

    public CompletableFuture<Product> save(Product product) {
        BoundStatement boundStatement = insertProduct.bind(
                product.getId(), product.getName(), product.getCategory(), product.getPrice());
        return cqlSession.executeAsync(boundStatement)
                .thenApply(asyncResultSet -> product) // When done, return the original product
                .toCompletableFuture();
    }

    public CompletableFuture<Void> saveAll(List<Product> products, int concurrency) {
        if (products == null || products.isEmpty() || concurrency <= 0) {
            return CompletableFuture.completedFuture(null);
        }

        // Partition the total list of products into sub-lists for concurrent processing.
        // The number of partitions is determined by the 'concurrency' parameter.
        List<List<Product>> partitions = new ArrayList<>();
        int totalSize = products.size();
        int partitionSize = (int) Math.ceil((double) totalSize / concurrency);

        for (int i = 0; i < totalSize; i += partitionSize) {
            partitions.add(products.subList(i, Math.min(i + partitionSize, totalSize)));
        }

        // Create a list of futures, one for each partition. Each of these will run concurrently.
        // The driver's request throttler will manage the combined load from all these tasks.
        List<CompletableFuture<Void>> partitionFutures = partitions.stream()
                .map(this::processProductPartition)
                .collect(Collectors.toList());

        // Return a single future that completes when all partition futures have completed.
        return CompletableFuture.allOf(partitionFutures.toArray(new CompletableFuture[0]));
    }

    /**
     * Processes a single partition of products, inserting them using batches.
     * This method is executed concurrently for each partition.
     * @param productPartition A sub-list of products to insert.
     * @return A CompletableFuture that completes when all batches for this partition are done.
     */
    private CompletableFuture<Void> processProductPartition(List<Product> productPartition) {
        // This semaphore provides application-level backpressure *within each partition*.
        // It limits the number of concurrent batch futures we manage in memory,
        // preventing the application from being overwhelmed. This value should be
        // smaller than the driver's throttler queue size.
        final Semaphore semaphore = new Semaphore(this.maxInFlightBatchesPerPartition);
        final List<CompletableFuture<?>> allFutures = new ArrayList<>();
        List<BatchableStatement<?>> statements = new ArrayList<>();

        for (Product product : productPartition) {
            statements.add(insertProduct.bind(
                    product.getId(), product.getName(), product.getCategory(), product.getPrice()));
            if (statements.size() == this.batchSize) {
                try {
                    semaphore.acquire(); // Wait for a slot to be available.
                    CompletableFuture<?> future = executeBatch(new ArrayList<>(statements))
                            .whenComplete((rs, ex) -> semaphore.release()); // Release the slot when done.
                    allFutures.add(future);
                    statements.clear();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return CompletableFuture.failedFuture(e);
                }
            }
        }

        if (!statements.isEmpty()) {
            try {
                semaphore.acquire();
                CompletableFuture<?> future = executeBatch(statements)
                        .whenComplete((rs, ex) -> semaphore.release());
                allFutures.add(future);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return CompletableFuture.failedFuture(e);
            }
        }

        return CompletableFuture.allOf(allFutures.toArray(new CompletableFuture[0]));
    }

    private CompletableFuture<AsyncResultSet> executeBatch(List<BatchableStatement<?>> statements) {
        BatchStatement batch = BatchStatement.builder(BatchType.UNLOGGED)
                .addStatements(statements)
                .build();
        return cqlSession.executeAsync(batch)
                .toCompletableFuture();
    }

    public CompletableFuture<Void> deleteAll() {
        // Note: TRUNCATE does not affect counter tables. The counter will be out of sync
        // after this operation. This is acceptable for a dev/test/demo tool.
        // A production-grade "delete all" would require a more complex solution.
        BoundStatement boundStatement = truncateProductTable.bind();
        return cqlSession.executeAsync(boundStatement)
                .thenAccept(rs -> {}) // We don't care about the result, just that it completed.
                .toCompletableFuture();
    }

    public CompletableFuture<Long> countAll(Optional<Integer> timeoutSeconds) {
        Duration effectiveTimeout = timeoutSeconds
                .map(Integer::longValue)
                .map(Duration::ofSeconds)
                .orElse(this.countQueryTimeout);

        BoundStatement boundStatement = countAllProducts.bind()
                .setConsistencyLevel(consistencyLevel)
                .setTimeout(effectiveTimeout);
        return cqlSession.executeAsync(boundStatement)
                .thenApply(asyncResultSet -> {
                    // The result of a COUNT(*) query is a single row with a single long value.
                    Row row = asyncResultSet.one();
                    return (row != null) ? row.getLong(0) : 0L;
                })
                .toCompletableFuture();
    }

    public CompletableFuture<List<Product>> findAll() {
        BoundStatement boundStatement = selectAllProducts.bind()
                .setPageSize(pageSize)
                .setConsistencyLevel(consistencyLevel);
        return cqlSession.executeAsync(boundStatement)
                .thenCompose(this::fetchAllRows)
                .toCompletableFuture();
    }
    
    public CompletableFuture<List<Product>> findByCategory(String category) {
        BoundStatement boundStatement = selectByCategory.bind(category)
                .setPageSize(pageSize)
                .setConsistencyLevel(consistencyLevel);
        return cqlSession.executeAsync(boundStatement)
                .thenCompose(this::fetchAllRows)
                .toCompletableFuture();
    }

    private Product mapRowToProduct(Row row) {
        return new Product(
            row.getUuid("id"),
            row.getString("name"),
            row.getString("category"),
            row.getDouble("price")
        );
    }

    /**
     * Iteratively fetches all pages for a given async result set and aggregates the rows.
     * This approach avoids deep recursion and potential StackOverflowErrors.
     * @param firstPage The first page of results from an async query.
     * @return A CompletableFuture that will complete with a list of all products from all pages.
     */
    private CompletableFuture<List<Product>> fetchAllRows(AsyncResultSet firstPage) {
        // The list that will accumulate all the products.
        final List<Product> allProducts = new ArrayList<>();

        // A function that processes one page and triggers the processing of the next.
        // This avoids deep stack recursion by chaining futures with thenCompose.
        Function<AsyncResultSet, CompletableFuture<List<Product>>> pageProcessor = new Function<>() {
            @Override
            public CompletableFuture<List<Product>> apply(AsyncResultSet currentPage) {
                for (Row row : currentPage.currentPage()) {
                    allProducts.add(mapRowToProduct(row));
                }
                if (currentPage.hasMorePages()) {
                    return currentPage.fetchNextPage().thenCompose(this).toCompletableFuture();
                }
                // This is the base case: no more pages, return the final accumulated list.
                return CompletableFuture.completedFuture(allProducts);
            }
        };

        // Start the process with the first page.
        return pageProcessor.apply(firstPage);
    }
}
