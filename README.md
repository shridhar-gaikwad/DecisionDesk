# DecisionDesk

Multi-tenant AI Knowledge & Decision Assistant. Organizations upload PDFs and get an embeddable assistant that answers from their own documents with page-level citations, combining an LLM with System 1 decision models.

> Status: project skeleton. Architecture and documentation are in progress.

## Tech stack

- Java 25
- Spring Boot 4.1
- Maven

## Prerequisites

- JDK 25
- Maven 3.9+

## Run locally

```bash
mvn spring-boot:run
```

Check it is running:

- http://localhost:8080/api/info
- http://localhost:8080/actuator/health

## Build and test

```bash
mvn clean verify
```

## Branching

All development happens on the `dev` branch.
