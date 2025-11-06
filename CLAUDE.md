# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

This is a Burp Suite extension for GraphQL security testing. It monitors HTTP proxy traffic, extracts GraphQL operations (queries, mutations, subscriptions), and identifies operations that may not be documented in the introspection schema. This helps security testers find hidden or undocumented API endpoints.

## Build Commands

```bash
# Build the extension JAR
./gradlew jar

# The output JAR will be in: build/libs/graphql-operations-extractor-1.0.0.jar

# Clean build artifacts
./gradlew clean
```

## Development Environment

- **Java Version**: 21 (required)
- **Build Tool**: Gradle with Kotlin DSL
- **Burp API**: Montoya API 2025.10 (compile-only dependency)
- **Main Source**: Single-file extension at [src/main/java/burp/GraphQLOperationsExtractor.java](src/main/java/burp/GraphQLOperationsExtractor.java)

## Architecture

### Core Components

The extension is a single Java class implementing `BurpExtension` with three main internal components:

1. **Operation Storage** (lines 76-77)
   - `operations` map: Stores unique GraphQL operations keyed by "type:name"
   - `operationRequests` map: Links each operation to its originating HTTP request
   - Both use `ConcurrentHashMap` for thread-safe proxy traffic processing

2. **Request Processing Pipeline**
   - `GraphQLRequestHandler` (lines 107-132): Proxy hook that intercepts all HTTP traffic
   - `isGraphQLRequest()` (lines 178-210): Heuristic detection of GraphQL requests via URL patterns, body content, and query parameters
   - `extractOperations()` (lines 215-253): Extracts GraphQL from JSON bodies or URL parameters
   - `parseGraphQLQuery()` (lines 258-321): Regex-based parser that identifies operation type, name, parameters, and body

3. **UI (ExtensionUI class, lines 378-665)**
   - Top panel: Introspection loader, type/search filters, refresh/export buttons
   - Table view: Shows operations with type, name, parameters, and introspection status
   - Request viewer: Displays full HTTP request for selected operation
   - Double-click or context menu to send operations to Burp Repeater

### Operation Detection Patterns

The extension detects GraphQL through multiple heuristics:

- **URL patterns**: `/graphql`, `/gql`, `/query`, or any path containing "graphql"
- **Body keywords**: presence of "query", "mutation", "subscription", or "operationName"
- **URL parameters**: `?query=...` parameters
- **Request body formats**: JSON with `query` field or raw GraphQL documents

### GraphQL Parsing Strategy

Two regex patterns handle different GraphQL formats:

1. **Named operations** (line 264-267): `(query|mutation|subscription)\s+(\w+)\s*(?:\(([^)]*)\))?\s*\{...}`
   - Matches: `query getUser($id: ID!) { user(id: $id) { name } }`

2. **Inline operations** (line 295-298): `\{\s*(\w+)\s*(?:\(([^)]*)\))?\s*(?:\{|$)`
   - Matches: `{ getUser(id: 1) { name } }`
   - Classified as "query" type by default

### Proxy Integration

The extension uses Montoya's `ProxyRequestHandler` interface:
- `handleRequestReceived()`: Captures requests as they arrive at Burp
- `handleRequestToBeSent()`: Captures requests before forwarding to server
- Both methods call `processRequest()` to extract operations
- Initial `processExistingHistory()` backfills operations from existing proxy history

### Introspection Comparison (Stub)

The introspection loading feature is currently stubbed (lines 576-607). The `GraphQLOperation.checkIntrospection()` method always returns `false`. To implement:
- Parse the loaded JSON file into the `introspectionSchema` map
- Extract operation names from schema's queryType, mutationType, and subscriptionType
- Update `checkIntrospection()` to mark operations found in schema as `true`

## Manual Compilation (Alternative to Gradle)

If Gradle is unavailable:

```bash
# Download Montoya API JAR first
# From: https://github.com/PortSwigger/montoya-api/releases

# Compile
mkdir -p build/classes
javac -cp "montoya-api-2025.10.jar" \
      -d build/classes \
      src/main/java/burp/GraphQLOperationsExtractor.java

# Package
jar cf graphql-operations-extractor.jar -C build/classes .
```

## Security Context

This is a **defensive security tool** for authorized penetration testing. The extension helps identify:
- Hidden or undocumented GraphQL operations
- Operations not exposed in introspection schema
- Debug endpoints in production environments
- Potential information disclosure through shadow APIs

The tool is read-only and does not modify traffic or perform attacks.
