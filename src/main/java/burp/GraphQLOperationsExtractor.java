package burp;

import burp.api.montoya.BurpExtension;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.core.ToolType;
import burp.api.montoya.http.message.HttpRequestResponse;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.proxy.http.InterceptedRequest;
import burp.api.montoya.proxy.http.ProxyRequestHandler;
import burp.api.montoya.proxy.http.ProxyRequestReceivedAction;
import burp.api.montoya.proxy.http.ProxyRequestToBeSentAction;
import burp.api.montoya.scanner.audit.issues.AuditIssue;
import burp.api.montoya.ui.UserInterface;
import burp.api.montoya.ui.editor.EditorOptions;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GraphQLOperationsExtractor implements BurpExtension {
    private MontoyaApi api;
    private MainUI mainUI;

    // Map of endpoint URL -> EndpointData
    private Map<String, EndpointData> endpoints = new ConcurrentHashMap<>();

    @Override
    public void initialize(MontoyaApi montoyaApi) {
        this.api = montoyaApi;
        api.extension().setName("GraphQL Operations Extractor");

        // Initialize main UI with tabbed interface
        this.mainUI = new MainUI();

        // Register tab
        api.userInterface().registerSuiteTab("GraphQL Ops", mainUI.getMainPanel());

        // Register proxy handler to capture GraphQL requests in real-time
        api.proxy().registerRequestHandler(new GraphQLRequestHandler());

        api.logging().logToOutput("GraphQL Operations Extractor loaded successfully!");
    }

    /**
     * Represents data for a single GraphQL endpoint
     */
    private class EndpointData {
        String endpointUrl;
        Map<String, GraphQLOperation> operations = new ConcurrentHashMap<>();
        Map<String, HttpRequestResponse> operationRequests = new ConcurrentHashMap<>();
        JsonObject introspectionSchema = null;

        EndpointData(String endpointUrl) {
            this.endpointUrl = endpointUrl;
        }
    }

    private class GraphQLRequestHandler implements ProxyRequestHandler {
        @Override
        public ProxyRequestReceivedAction handleRequestReceived(InterceptedRequest interceptedRequest) {
            HttpRequestResponse captured = HttpRequestResponse.httpRequestResponse(interceptedRequest, null);
            processRequest(captured);
            return ProxyRequestReceivedAction.continueWith(interceptedRequest);
        }

        @Override
        public ProxyRequestToBeSentAction handleRequestToBeSent(InterceptedRequest interceptedRequest) {
            HttpRequestResponse captured = HttpRequestResponse.httpRequestResponse(interceptedRequest, null);
            processRequest(captured);
            return ProxyRequestToBeSentAction.continueWith(interceptedRequest);
        }
    }

    private void loadProxyHistory() {
        api.logging().logToOutput("Loading proxy history...");
        var proxyHistory = api.proxy().history();

        SwingUtilities.invokeLater(() -> {
            mainUI.setStatus("Processing proxy history...");
        });

        int processedCount = 0;
        for (var item : proxyHistory) {
            HttpRequestResponse captured = HttpRequestResponse.httpRequestResponse(item.request(), item.response());
            if (processRequest(captured)) {
                processedCount++;
            }
        }

        final int finalCount = processedCount;
        SwingUtilities.invokeLater(() -> {
            mainUI.setStatus("Loaded " + finalCount + " GraphQL requests from " + endpoints.size() + " endpoint(s)");
            mainUI.refreshAllTabs();
        });
    }

    private boolean processRequest(HttpRequestResponse requestResponse) {
        if (requestResponse == null || requestResponse.request() == null) {
            return false;
        }

        var request = requestResponse.request();
        if (!isGraphQLRequest(request)) {
            return false;
        }

        String endpointUrl = extractEndpointUrl(request);
        extractOperations(endpointUrl, request, requestResponse);
        return true;
    }

    private String extractEndpointUrl(HttpRequest request) {
        // Extract base URL (protocol + host + port + path)
        String url = request.url();

        // Remove query parameters
        int queryIndex = url.indexOf('?');
        if (queryIndex > 0) {
            url = url.substring(0, queryIndex);
        }

        return url;
    }

    private boolean isGraphQLRequest(HttpRequest request) {
        String body = request.bodyToString();
        String path = request.path();

        // Check path
        if (path != null && (path.toLowerCase().contains("graphql") ||
                             path.toLowerCase().contains("/gql") ||
                             path.contains("/query"))) {
            return true;
        }

        // Check body for GraphQL content
        if (body != null && !body.isEmpty()) {
            return body.contains("query") || body.contains("mutation") ||
                   body.contains("subscription") || body.contains("operationName");
        }

        // Check parameters
        for (var param : request.parameters()) {
            if (param.name().equals("query") ||
                (param.value() != null && param.value().contains("query"))) {
                return true;
            }
        }

        return false;
    }

    private void extractOperations(String endpointUrl, HttpRequest request, HttpRequestResponse fullRequest) {
        String body = request.bodyToString();

        // Get or create endpoint data
        EndpointData endpoint = endpoints.computeIfAbsent(endpointUrl, k -> {
            EndpointData newEndpoint = new EndpointData(endpointUrl);
            SwingUtilities.invokeLater(() -> mainUI.addEndpointTab(endpointUrl, newEndpoint));
            return newEndpoint;
        });

        // Try to parse as JSON first
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (json.has("query")) {
                String query = json.get("query").getAsString();
                parseGraphQLQuery(endpoint, query, fullRequest);
            }
        } catch (Exception e) {
            // Not JSON, try to parse as raw GraphQL
            parseGraphQLQuery(endpoint, body, fullRequest);
        }

        // Also check URL parameters
        for (var param : request.parameters()) {
            if (param.name().equals("query")) {
                parseGraphQLQuery(endpoint, param.value(), fullRequest);
            }
        }
    }

    private void parseGraphQLQuery(EndpointData endpoint, String query, HttpRequestResponse requestResponse) {
        if (query == null || query.isEmpty()) return;

        // Regex patterns for different operation types
        Pattern operationPattern = Pattern.compile(
            "(query|mutation|subscription)\\s+(\\w+)\\s*(?:\\(([^)]*)\\))?\\s*\\{([^}]+(?:\\{[^}]*\\})*[^}]*)\\}",
            Pattern.DOTALL | Pattern.MULTILINE
        );

        Matcher matcher = operationPattern.matcher(query);
        boolean foundNamedOperation = false;

        while (matcher.find()) {
            foundNamedOperation = true;
            String type = matcher.group(1);
            String name = matcher.group(2);
            String params = matcher.group(3);
            String body = matcher.group(4);

            if (name == null) {
                name = "Anonymous" + type.substring(0, 1).toUpperCase() + type.substring(1);
            }

            GraphQLOperation operation = new GraphQLOperation(endpoint, type, name, params, body);
            String key = type + ":" + name;

            if (!endpoint.operations.containsKey(key)) {
                endpoint.operations.put(key, operation);
                endpoint.operationRequests.put(key, requestResponse);

                SwingUtilities.invokeLater(() -> {
                    mainUI.addOperationToTab(endpoint.endpointUrl, operation);
                });
            }
        }

        // Only try to match inline operations if we didn't find any named operations
        // This prevents extracting field names from properly named operations
        if (!foundNamedOperation) {
            Pattern inlinePattern = Pattern.compile(
                "\\{\\s*(\\w+)\\s*(?:\\(([^)]*)\\))?\\s*(?:\\{|$)",
                Pattern.DOTALL
            );

            Matcher inlineMatcher = inlinePattern.matcher(query);
            if (inlineMatcher.find()) {
                String fieldName = inlineMatcher.group(1);
                String params = inlineMatcher.group(2);

                // Check if it's a known operation type
                if (!fieldName.equals("query") && !fieldName.equals("mutation") && !fieldName.equals("subscription")) {
                    GraphQLOperation operation = new GraphQLOperation(endpoint, "query", fieldName, params, query);
                    String key = "query:" + fieldName;

                    if (!endpoint.operations.containsKey(key)) {
                        endpoint.operations.put(key, operation);
                        endpoint.operationRequests.put(key, requestResponse);

                        SwingUtilities.invokeLater(() -> {
                            mainUI.addOperationToTab(endpoint.endpointUrl, operation);
                        });
                    }
                }
            }
        }
    }

    private class GraphQLOperation {
        EndpointData endpoint;
        String type;
        String name;
        List<String> parameters;
        String body;
        boolean inIntrospection = false;

        GraphQLOperation(EndpointData endpoint, String type, String name, String params, String body) {
            this.endpoint = endpoint;
            this.type = type;
            this.name = name;
            this.parameters = parseParameters(params);
            this.body = body;
            this.inIntrospection = checkIntrospection(type, name);
        }

        private List<String> parseParameters(String params) {
            List<String> result = new ArrayList<>();
            if (params != null && !params.isEmpty()) {
                String[] parts = params.split(",");
                for (String part : parts) {
                    part = part.trim();
                    if (!part.isEmpty()) {
                        if (part.contains(":")) {
                            String paramName = part.substring(0, part.indexOf(":")).trim();
                            paramName = paramName.replace("$", "");
                            result.add(paramName);
                        } else {
                            result.add(part);
                        }
                    }
                }
            }
            return result;
        }

        private boolean checkIntrospection(String type, String name) {
            if (endpoint.introspectionSchema == null) return false;

            try {
                JsonObject schema = endpoint.introspectionSchema.getAsJsonObject("__schema");
                String fieldName = type.equals("query") ? "queryType" :
                                  type.equals("mutation") ? "mutationType" : "subscriptionType";

                if (schema.has(fieldName) && !schema.get(fieldName).isJsonNull()) {
                    JsonObject typeObj = schema.getAsJsonObject(fieldName);
                    String typeName = typeObj.get("name").getAsString();

                    // Search in types array
                    JsonArray types = schema.getAsJsonArray("types");
                    for (JsonElement typeElem : types) {
                        JsonObject typeObject = typeElem.getAsJsonObject();
                        if (typeObject.get("name").getAsString().equals(typeName)) {
                            JsonArray fields = typeObject.getAsJsonArray("fields");
                            if (fields != null) {
                                for (JsonElement field : fields) {
                                    if (field.getAsJsonObject().get("name").getAsString().equals(name)) {
                                        return true;
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                api.logging().logToError("Error checking introspection: " + e.getMessage());
            }

            return false;
        }

        void updateIntrospectionStatus() {
            this.inIntrospection = checkIntrospection(this.type, this.name);
        }
    }

    /**
     * Main UI with tabbed interface for multiple endpoints
     */
    private class MainUI {
        private JPanel mainPanel;
        private JTabbedPane tabbedPane;
        private JLabel statusLabel;
        private Map<String, EndpointTabUI> endpointTabs = new HashMap<>();

        MainUI() {
            createUI();
        }

        private void createUI() {
            mainPanel = new JPanel(new BorderLayout());

            // Top panel with global controls
            JPanel topPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));

            JButton loadHistoryBtn = new JButton("Load Proxy History");
            loadHistoryBtn.addActionListener(e -> loadProxyHistory());
            topPanel.add(loadHistoryBtn);

            mainPanel.add(topPanel, BorderLayout.NORTH);

            // Tabbed pane for endpoints
            tabbedPane = new JTabbedPane();
            mainPanel.add(tabbedPane, BorderLayout.CENTER);

            // Status bar
            statusLabel = new JLabel("Ready - Click 'Load Proxy History' to start");
            statusLabel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
            mainPanel.add(statusLabel, BorderLayout.SOUTH);
        }

        void setStatus(String status) {
            statusLabel.setText(status);
        }

        void addEndpointTab(String endpointUrl, EndpointData endpoint) {
            if (!endpointTabs.containsKey(endpointUrl)) {
                EndpointTabUI tabUI = new EndpointTabUI(endpointUrl, endpoint);
                endpointTabs.put(endpointUrl, tabUI);

                // Create a short label for the tab (just the path)
                String tabLabel = getShortEndpointLabel(endpointUrl);
                tabbedPane.addTab(tabLabel, tabUI.getPanel());
                tabbedPane.setToolTipTextAt(tabbedPane.getTabCount() - 1, endpointUrl);
            }
        }

        private String getShortEndpointLabel(String url) {
            try {
                // Extract just host and path
                String label = url.replaceFirst("^https?://", "");
                if (label.length() > 30) {
                    label = "..." + label.substring(label.length() - 27);
                }
                return label;
            } catch (Exception e) {
                return url;
            }
        }

        void addOperationToTab(String endpointUrl, GraphQLOperation operation) {
            EndpointTabUI tabUI = endpointTabs.get(endpointUrl);
            if (tabUI != null) {
                tabUI.addOperation(operation);
            }
        }

        void refreshAllTabs() {
            for (EndpointTabUI tabUI : endpointTabs.values()) {
                tabUI.refreshTable();
            }
        }

        JPanel getMainPanel() {
            return mainPanel;
        }
    }

    /**
     * UI for a single endpoint tab
     */
    private class EndpointTabUI {
        private String endpointUrl;
        private EndpointData endpoint;
        private JPanel panel;
        private DefaultTableModel tableModel;
        private JTable operationsTable;
        private JCheckBox filterNonIntrospection;
        private JComboBox<String> typeFilter;
        private JTextField searchField;
        private JTextArea requestViewer;
        private JLabel introspectionStatusLabel;

        EndpointTabUI(String endpointUrl, EndpointData endpoint) {
            this.endpointUrl = endpointUrl;
            this.endpoint = endpoint;
            createUI();
        }

        private void createUI() {
            panel = new JPanel(new BorderLayout());

            // Top panel with endpoint-specific controls
            JPanel topPanel = new JPanel(new BorderLayout());

            // Endpoint info
            JPanel infoPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
            infoPanel.add(new JLabel("Endpoint: " + endpointUrl));
            topPanel.add(infoPanel, BorderLayout.NORTH);

            // Controls
            JPanel controlsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));

            JButton loadIntrospectionBtn = new JButton("Load Introspection");
            loadIntrospectionBtn.addActionListener(e -> loadIntrospectionFile());
            controlsPanel.add(loadIntrospectionBtn);

            JButton removeIntrospectionBtn = new JButton("Remove Introspection");
            removeIntrospectionBtn.addActionListener(e -> removeIntrospection());
            controlsPanel.add(removeIntrospectionBtn);

            introspectionStatusLabel = new JLabel("No introspection loaded");
            introspectionStatusLabel.setForeground(Color.GRAY);
            controlsPanel.add(introspectionStatusLabel);

            controlsPanel.add(Box.createHorizontalStrut(20));

            controlsPanel.add(new JLabel("Type:"));
            typeFilter = new JComboBox<>(new String[]{"All", "query", "mutation", "subscription"});
            typeFilter.addActionListener(e -> applyFilters());
            controlsPanel.add(typeFilter);

            filterNonIntrospection = new JCheckBox("Show only non-introspection operations");
            filterNonIntrospection.addActionListener(e -> applyFilters());
            controlsPanel.add(filterNonIntrospection);

            controlsPanel.add(new JLabel("Search:"));
            searchField = new JTextField(15);
            searchField.addKeyListener(new KeyAdapter() {
                public void keyReleased(KeyEvent e) {
                    applyFilters();
                }
            });
            controlsPanel.add(searchField);

            JButton exportBtn = new JButton("Export");
            exportBtn.addActionListener(e -> exportOperations());
            controlsPanel.add(exportBtn);

            topPanel.add(controlsPanel, BorderLayout.CENTER);
            panel.add(topPanel, BorderLayout.NORTH);

            // Table
            String[] columns = {"Type", "Name", "Parameters", "In Introspection"};
            tableModel = new DefaultTableModel(columns, 0) {
                @Override
                public boolean isCellEditable(int row, int column) {
                    return false;
                }

                @Override
                public Class<?> getColumnClass(int column) {
                    if (column == 3) return Boolean.class;
                    return String.class;
                }
            };

            operationsTable = new JTable(tableModel);
            operationsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            operationsTable.getSelectionModel().addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    showSelectedRequest();
                }
            });

            // Add double-click to send to Repeater
            operationsTable.addMouseListener(new MouseAdapter() {
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        sendToRepeater();
                    }
                }
            });

            // Add context menu
            JPopupMenu popupMenu = new JPopupMenu();
            JMenuItem sendToRepeaterItem = new JMenuItem("Send to Repeater");
            sendToRepeaterItem.addActionListener(e -> sendToRepeater());
            popupMenu.add(sendToRepeaterItem);
            operationsTable.setComponentPopupMenu(popupMenu);

            JScrollPane tableScroll = new JScrollPane(operationsTable);

            // Request viewer
            requestViewer = new JTextArea();
            requestViewer.setEditable(false);
            requestViewer.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            JScrollPane requestScroll = new JScrollPane(requestViewer);

            // Split pane
            JSplitPane splitPane = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, requestScroll);
            splitPane.setDividerLocation(300);
            splitPane.setResizeWeight(0.6);

            panel.add(splitPane, BorderLayout.CENTER);
        }

        void addOperation(GraphQLOperation op) {
            String params = String.join(", ", op.parameters);
            tableModel.addRow(new Object[]{op.type, op.name, params, op.inIntrospection});
        }

        void refreshTable() {
            tableModel.setRowCount(0);
            for (GraphQLOperation op : endpoint.operations.values()) {
                addOperation(op);
            }
            applyFilters();
        }

        private void applyFilters() {
            TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(tableModel);
            operationsTable.setRowSorter(sorter);

            List<RowFilter<Object, Object>> filters = new ArrayList<>();

            // Type filter
            String selectedType = (String) typeFilter.getSelectedItem();
            if (!"All".equals(selectedType)) {
                filters.add(RowFilter.regexFilter(selectedType, 0));
            }

            // Introspection filter
            if (filterNonIntrospection.isSelected()) {
                filters.add(RowFilter.regexFilter("false", 3));
            }

            // Search filter
            String searchText = searchField.getText();
            if (!searchText.isEmpty()) {
                filters.add(RowFilter.regexFilter("(?i)" + searchText, 1));
            }

            if (!filters.isEmpty()) {
                sorter.setRowFilter(RowFilter.andFilter(filters));
            }
        }

        private void showSelectedRequest() {
            int row = operationsTable.getSelectedRow();
            if (row >= 0) {
                row = operationsTable.convertRowIndexToModel(row);
                String type = (String) tableModel.getValueAt(row, 0);
                String name = (String) tableModel.getValueAt(row, 1);
                String key = type + ":" + name;

                HttpRequestResponse req = endpoint.operationRequests.get(key);
                if (req != null && req.request() != null) {
                    requestViewer.setText(req.request().toString());
                }
            }
        }

        private void sendToRepeater() {
            int row = operationsTable.getSelectedRow();
            if (row >= 0) {
                row = operationsTable.convertRowIndexToModel(row);
                String type = (String) tableModel.getValueAt(row, 0);
                String name = (String) tableModel.getValueAt(row, 1);
                String key = type + ":" + name;

                HttpRequestResponse req = endpoint.operationRequests.get(key);
                if (req != null) {
                    api.repeater().sendToRepeater(req.request(), name);
                    mainUI.setStatus("Sent " + name + " to Repeater");
                }
            }
        }

        private void loadIntrospectionFile() {
            JFileChooser fileChooser = new JFileChooser();
            fileChooser.setFileFilter(new FileNameExtensionFilter("JSON Files", "json"));

            if (fileChooser.showOpenDialog(panel) == JFileChooser.APPROVE_OPTION) {
                try {
                    File file = fileChooser.getSelectedFile();
                    String content = new String(Files.readAllBytes(file.toPath()));

                    JsonObject json = JsonParser.parseString(content).getAsJsonObject();

                    // Check if it's an introspection response
                    if (json.has("data") && json.getAsJsonObject("data").has("__schema")) {
                        endpoint.introspectionSchema = json.getAsJsonObject("data");
                    } else if (json.has("__schema")) {
                        endpoint.introspectionSchema = json;
                    } else {
                        JOptionPane.showMessageDialog(panel,
                            "Invalid introspection file format",
                            "Error",
                            JOptionPane.ERROR_MESSAGE);
                        return;
                    }

                    // Update all operations with introspection data
                    for (GraphQLOperation op : endpoint.operations.values()) {
                        op.updateIntrospectionStatus();
                    }

                    introspectionStatusLabel.setText("Introspection loaded: " + file.getName());
                    introspectionStatusLabel.setForeground(new Color(0, 128, 0));

                    refreshTable();
                    mainUI.setStatus("Introspection loaded for " + endpointUrl);

                } catch (Exception e) {
                    JOptionPane.showMessageDialog(panel,
                        "Error loading file: " + e.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
                }
            }
        }

        private void removeIntrospection() {
            if (endpoint.introspectionSchema == null) {
                JOptionPane.showMessageDialog(panel,
                    "No introspection is currently loaded",
                    "Info",
                    JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            int result = JOptionPane.showConfirmDialog(panel,
                "Are you sure you want to remove the introspection schema for this endpoint?",
                "Confirm Remove",
                JOptionPane.YES_NO_OPTION);

            if (result == JOptionPane.YES_OPTION) {
                endpoint.introspectionSchema = null;

                // Update all operations
                for (GraphQLOperation op : endpoint.operations.values()) {
                    op.updateIntrospectionStatus();
                }

                introspectionStatusLabel.setText("No introspection loaded");
                introspectionStatusLabel.setForeground(Color.GRAY);

                refreshTable();
                mainUI.setStatus("Introspection removed for " + endpointUrl);
            }
        }

        private void exportOperations() {
            JFileChooser fileChooser = new JFileChooser();
            String filename = "graphql_operations_" + getShortEndpointLabel(endpointUrl).replaceAll("[^a-zA-Z0-9]", "_") + ".json";
            fileChooser.setSelectedFile(new File(filename));

            if (fileChooser.showSaveDialog(panel) == JFileChooser.APPROVE_OPTION) {
                try {
                    File file = fileChooser.getSelectedFile();

                    JsonObject export = new JsonObject();
                    export.addProperty("endpoint", endpointUrl);
                    export.addProperty("hasIntrospection", endpoint.introspectionSchema != null);

                    JsonArray queries = new JsonArray();
                    JsonArray mutations = new JsonArray();
                    JsonArray subscriptions = new JsonArray();

                    for (Map.Entry<String, GraphQLOperation> entry : endpoint.operations.entrySet()) {
                        GraphQLOperation op = entry.getValue();
                        JsonObject opJson = new JsonObject();
                        opJson.addProperty("name", op.name);
                        opJson.addProperty("parameters", String.join(", ", op.parameters));
                        opJson.addProperty("inIntrospection", op.inIntrospection);

                        switch (op.type) {
                            case "query":
                                queries.add(opJson);
                                break;
                            case "mutation":
                                mutations.add(opJson);
                                break;
                            case "subscription":
                                subscriptions.add(opJson);
                                break;
                        }
                    }

                    export.add("queries", queries);
                    export.add("mutations", mutations);
                    export.add("subscriptions", subscriptions);
                    export.addProperty("total", endpoint.operations.size());

                    Gson gson = new GsonBuilder().setPrettyPrinting().create();
                    try (FileWriter writer = new FileWriter(file)) {
                        gson.toJson(export, writer);
                    }

                    mainUI.setStatus("Exported " + endpoint.operations.size() + " operations to " + file.getName());

                } catch (Exception e) {
                    JOptionPane.showMessageDialog(panel,
                        "Error exporting: " + e.getMessage(),
                        "Error",
                        JOptionPane.ERROR_MESSAGE);
                }
            }
        }

        private String getShortEndpointLabel(String url) {
            return mainUI.getShortEndpointLabel(url);
        }

        JPanel getPanel() {
            return panel;
        }
    }
}
