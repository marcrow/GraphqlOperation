# GraphQL Operations Extractor for Burp Suite

## Description
A Burp Suite extension that automatically extracts and analyzes GraphQL operations from proxy history. It identifies unique queries, mutations, and subscriptions, compares them with introspection schema, and helps identify operations that might not be documented.

## Features

### 1. Automatic Operation Extraction
- Monitors proxy traffic in real-time
- Extracts GraphQL operations from:
  - JSON request bodies
  - URL parameters
  - Raw GraphQL queries
  - Inline operations

### 2. Operation Management
- **Deduplication**: Each operation is stored only once
- **Classification**: Operations are sorted by type (query, mutation, subscription)
- **Parameter Extraction**: Automatically parses operation parameters
- **Request Linking**: Each operation links to its original HTTP request

### 3. Introspection Comparison
- Load introspection schema from JSON file
- Automatically marks operations found/not found in introspection
- Filter to show only non-documented operations
- Helps identify shadow/hidden API endpoints

### 4. User Interface
- **Table View**: Shows all operations with their details
  - Type (query/mutation/subscription)
  - Operation name
  - Parameters list
  - Introspection status
- **Filters**:
  - Filter by operation type
  - Show only non-introspection operations
  - Search by operation name
- **Request Viewer**: Shows full HTTP request for selected operation
- **Double-click**: Send operation to Repeater for testing

### 5. Export Functionality
- Export all operations to JSON format
- Organized by type (queries, mutations, subscriptions)
- Includes introspection status for each operation

## Installation

### Option 1: Using Pre-compiled JAR
1. Download the JAR file from releases
2. In Burp Suite, go to Extensions → Installed
3. Click "Add"
4. Select the JAR file
5. Click "Next" and the extension will be loaded

### Option 2: Compile from Source

#### Prerequisites
- Java 21 or higher
- Gradle (optional)
- Burp Suite Professional or Community Edition

#### With Gradle:
```bash
# Clone or download the source
cd graphql-operations-extractor

# Build the extension
./gradlew jar

# The JAR will be in build/libs/
```

#### Without Gradle (Manual compilation):
```bash
# Download Montoya API JAR from:
# https://github.com/PortSwigger/montoya-api/releases

# Create build directory
mkdir -p build/classes

# Compile
javac -cp "montoya-api-2025.5.jar" \
      -d build/classes \
      src/main/java/burp/GraphQLOperationsExtractor.java

# Create JAR
jar cf graphql-operations-extractor.jar \
    -C build/classes .

# Load the JAR in Burp Suite
```

## Usage

### 1. Initial Setup
1. After loading the extension, a new tab "GraphQL Ops" will appear in Burp
2. The extension automatically processes existing proxy history
3. It will also monitor new traffic in real-time

### 2. Loading Introspection Schema
1. Run an introspection query against your target GraphQL endpoint
2. Save the response as JSON
3. Click "Load Introspection" in the extension
4. Select the JSON file
5. The extension will mark which operations exist in the schema

### 3. Finding Hidden Operations
1. Enable "Show only non-introspection operations" checkbox
2. These are operations found in traffic but not in the introspection
3. These might be:
   - Development/debug endpoints
   - Admin-only operations
   - Deprecated but still active endpoints
   - Hidden functionality

### 4. Analyzing Operations
1. Click on any operation to see its full HTTP request
2. Double-click to send it to Repeater
3. Use filters to narrow down operations:
   - Type filter: Show only queries, mutations, or subscriptions
   - Search: Find operations by name
   - Introspection filter: Show only undocumented operations

### 5. Exporting Results
1. Click "Export" button
2. Choose location for JSON file
3. The export includes:
   - All unique operations organized by type
   - Parameter lists
   - Introspection status
   - Total count of operations

## Operation Detection Patterns

The extension detects GraphQL operations through:

1. **Standard GraphQL Endpoints**:
   - `/graphql`
   - `/gql`
   - `/query`
   - `/api/graphql`

2. **Request Body Patterns**:
   - JSON with `query` field
   - JSON with `operationName` field
   - Raw GraphQL queries
   - Operations with variables

3. **URL Parameters**:
   - `?query=...`
   - GET requests with GraphQL queries

## Example Introspection File Format

The extension accepts introspection responses in this format:
```json
{
  "data": {
    "__schema": {
      "queryType": {
        "name": "Query",
        "fields": [...]
      },
      "mutationType": {
        "name": "Mutation",
        "fields": [...]
      },
      "types": [...]
    }
  }
}
```

## Tips for Finding Hidden Operations

1. **Browse the Application Thoroughly**: 
   - Use all features to generate traffic
   - Check developer console for GraphQL requests
   - Look for batch queries

2. **Check Error Messages**:
   - Failed operations still get recorded
   - Error responses might reveal operation names

3. **Compare with Documentation**:
   - Load official introspection
   - Filter non-introspection operations
   - These are your potential targets

4. **Monitor WebSocket Traffic**:
   - GraphQL subscriptions often use WebSockets
   - The extension captures these as well

## Troubleshooting

### Extension Not Loading
- Ensure you're using Burp Suite 2023.10 or later
- Check Java compatibility (requires Java 21)
- Verify the JAR file isn't corrupted

### Operations Not Detected
- Check if requests are actually GraphQL
- Ensure proxy intercept is not dropping requests
- Try the "Refresh" button to reprocess history

### Introspection Not Working
- Verify JSON file format is correct
- Check for complete introspection response
- Ensure the schema includes all type definitions

## Security Notes

This tool is designed for authorized security testing only. Always ensure you have permission before testing any GraphQL API. The extension helps identify:

- Unauthorized operations
- Information disclosure through hidden queries
- Missing access controls on mutations
- Debug endpoints in production

## Contributing

Feel free to submit issues and enhancement requests!

## License

MIT License - See LICENSE file for details

## Author

Created for GraphQL security testing and analysis.
