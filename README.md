# MasruFi Framework

This project implements various Sharia-compliant financing models, integrated with cryptocurrency banking concepts, following Domain-Driven Design (DDD) and Hexagonal Architecture principles.

## Getting Started

These instructions will get you a copy of the project up and running on your local machine for development and testing purposes.

### Prerequisites

*   Java Development Kit (JDK) 21 or later
*   Gradle (wrapper included)

### Building the Project

To build the project, navigate to the root directory of the project and run the following command:

```bash
./gradlew build
```

### Running Tests

To run all unit tests, use the following command:

```bash
./gradlew test
```

## Project Structure

*   `src/main/java/com/masrufi/framework/domain`: Contains the core domain models for each Sharia financing contract.
*   `src/main/java/com/masrufi/framework/domain/common`: Contains shared value objects like `Money`.
*   `src/test/java/com/masrufi/framework/domain`: Contains unit tests for the domain models.
*   `docs`: Contains architectural documentation, API specifications, and diagrams.

## Sharia Financing Models Implemented

*   **Murabaha:** Cost-plus financing
*   **Musharakah:** Partnership financing
*   **Ijarah:** Lease financing
*   **Salam:** Forward sale financing
*   **Istisna:** Manufacturing financing
*   **Qard Hassan:** Benevolent loan
