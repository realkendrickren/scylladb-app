# ScyllaDB Spring Boot Demo Application

This project is a demonstration of a Spring Boot application using ScyllaDB as its database. Recommend to deploy with Docker and run, see the section "How to Deploy with Docker" down below.

## How to Run Locally

1.  **Build the project:**
    ```bash
    ./mvnw clean install
    ```

2.  **Run the application:**
    (Requires a running ScyllaDB instance accessible at `127.0.0.1:9042`)
    ```bash
    ./mvnw spring-boot:run
    ```
    The application will be available at `http://localhost:8080`.

## How to Deploy with Docker - recommended option

This project is configured to be deployed as a standalone container that connects to an existing ScyllaDB cluster.

**Prerequisites:**
- Docker
- Docker Compose
- An existing Docker network that your ScyllaDB cluster uses.

### Configuration

1.  **Network:** Ensure your ScyllaDB cluster is running on a specific Docker network (e.g., `scylla-cluster-net`). If you don't have one, you can create it:
    ```bash
    docker network create --driver=bridge --subnet=192.168.100.0/24 scylla-cluster-net
    ```
    Then, make sure your ScyllaDB container(s) are attached to this network.

2.  **`docker-compose.yml`:** Open the `docker-compose.yml` file in this project and update the `environment` section:
    -   Set `SCYLLADB_SERVERS` to a comma-separated list of your ScyllaDB node container names (e.g., `node1,node2,node3`).
    -   Ensure `scylla-cluster-net` at the bottom of the file matches the name of your Docker network.
    -   Set `SCYLLADB_USERNAME` and `SCYLLADB_PASSWORD` to match your cluster's credentials.
    -   Optionally, set `SCYLLADB_REPLICATION_FACTOR` if you need a value other than the default of 3 (e.g., 1 for a single-node test cluster).
    -   Optionally, set `SCYLLADB_REQUEST_TIMEOUT` if you need a value other than the default of 10 seconds.
    -   Optionally, set `SCYLLADB_QUERY_COUNT_TIMEOUT` for the total product count query if you need a value other than the default of 30 seconds.
    -   Optionally, set `SCYLLADB_THROTTLER_MAX_REQUESTS` to control the maximum number of concurrent requests the application will send to the database.
    -   Optionally, set `SCYLLADB_THROTTLER_MAX_QUEUE_SIZE` to increase the request queue size for very large bulk data loads.
    -   Optionally, set `SCYLLADB_QUERY_BATCH_SIZE` to tune the number of statements per batch for data loading. The default is 100.
    -   Optionally, set `SCYLLADB_QUERY_MAX_IN_FLIGHT_BATCHES` to tune the application-level backpressure for data loading.
    -   Optionally, set `SPRING_MVC_ASYNC_REQUEST_TIMEOUT` to adjust the timeout for asynchronous HTTP requests (in milliseconds).
### Deployment

1.  **Build and start the application container:**
    With your ScyllaDB cluster already running, execute the following command from the project root:
    ```bash
    docker-compose up --build -d
    ```
    This will build the Ubuntu-based application image and start it in detached mode. The application will be available at `http://localhost:8080`.

2.  **Stop the application:**
    ```bash
    docker-compose down
    ```

## API Endpoints

Here are some examples of how to interact with the application's RESTful API using `curl`.

### 1. Create a Single Product

This command creates a new product by sending a JSON payload.

```bash
curl -X POST http://localhost:8080/products \
-H "Content-Type: application/json" \
-d '{
  "name": "E-Reader",
  "category": "Electronics",
  "price": 250.50
}'
```

### 2. Generate Random Products

This command populates the database with a specified number of randomly generated products. You can control the number of products with the `count` parameter and the level of application-level parallelism with the `concurrency` parameter. The application uses internal backpressure and the driver's request throttler to load data safely and efficiently.

If the `concurrency` parameter is omitted, it defaults to `1`.

```bash
curl -X POST "http://localhost:8080/products/generate?count=10000&concurrency=10"
```

### 3. Get All Products
 
This command retrieves all products from the database.

```bash
curl -X GET "http://localhost:8080/products"
```

### 4. Get Products by Category

This command retrieves all products belonging to a specific category.

```bash
curl -X GET "http://localhost:8080/products/category/Electronics"
```

### 5. Get the Total Number of Products 

This command retrieves the total number of products, and the parameter timeout (unit: second) is optional. Use the timeout parameter to control the timeout if it runs too slow.

```bash
curl -X GET "http://localhost:8080/products/count?timeout=60"
```

### 6. Delete All Products 

This command cleans up the table by deleting all the products.

```bash
curl -X "DELETE http://localhost:8080/products"
```