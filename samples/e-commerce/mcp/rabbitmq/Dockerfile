FROM supercorp/supergateway:4.2.4-uvx
ENV UV_TOOL_BIN_DIR=/usr/local/bin
RUN uv tool install amq-mcp-server-rabbitmq==4.0.0
ENTRYPOINT ["supergateway", "--stdio", "amq-mcp-server-rabbitmq", "--outputTransport", "streamableHttp", "--stateful", "--port", "8000"]
