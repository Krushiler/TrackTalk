if (config.devServer) {
    config.devServer.port = 8081;
    // TrackTalk uses /ws for its own WebSocket connection.
    config.devServer.webSocketServer = {
        type: "ws",
        options: { path: "/webpack-dev-server-ws" },
    };
    config.devServer.proxy = [
        ...(config.devServer.proxy ?? []),
        {
            pathFilter: ["/login", "/refresh", "/health", "/users", "/ws"],
            target: process.env.TRACKTALK_WEB_API_TARGET || "http://127.0.0.1:8080",
            changeOrigin: true,
            ws: true,
        },
    ];
}
