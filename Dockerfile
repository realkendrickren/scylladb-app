# Stage 1: Build the application using Maven
# Use a specific version of the Maven image with JDK 17 to match pom.xml
FROM maven:3.9-eclipse-temurin-17 AS builder

# Set the working directory in the container
WORKDIR /app

# Copy pom.xml first to leverage Docker's layer caching.
# This layer is only rebuilt when pom.xml or wrapper files change.
COPY pom.xml .

# Generate the Maven wrapper from pom.xml. This makes the build self-contained.
# Now we can use ./mvnw for subsequent steps.
RUN mvn wrapper:wrapper

# Download dependencies using the wrapper. This is a separate layer for caching.
RUN ./mvnw dependency:go-offline -B

# Copy the rest of the application's source code
COPY src ./src

# Package the application, skipping the tests.
# The resulting JAR will be in /app/target/
RUN ./mvnw package -DskipTests

# Stage 2: Create the final, smaller runtime image
# Use a slim JRE for a smaller footprint
FROM eclipse-temurin:17-jre-focal

# Install curl for the healthcheck command in docker-compose.
RUN apt-get update && apt-get install -y curl && \
    rm -rf /var/lib/apt/lists/*

WORKDIR /app

# Argument to specify the JAR file path. This makes it easier to find the JAR.
ARG JAR_FILE_PATH=target/scylladb-app-*.jar

# Copy the application JAR from the builder stage
COPY --from=builder /app/${JAR_FILE_PATH} app.jar

# Copy the entrypoint script and make it executable
COPY entrypoint.sh .
RUN chmod +x entrypoint.sh

# Expose the port the application will run on
EXPOSE 8080

# The command to run the application
ENTRYPOINT ["./entrypoint.sh"]