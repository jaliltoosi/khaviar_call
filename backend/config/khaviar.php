<?php

return [
    /*
     * How long a device presence heartbeat is considered fresh. Phase 3 replaces
     * this REST heartbeat with WebSocket/Redis based presence, keeping the same TTL.
     */
    'presence_ttl_seconds' => (int) env('KHAVIAR_PRESENCE_TTL_SECONDS', 30),

    'max_devices_per_user' => (int) env('KHAVIAR_MAX_DEVICES_PER_USER', 10),

    'recovery_code_count' => (int) env('KHAVIAR_RECOVERY_CODE_COUNT', 8),

    'auth_rate_limit' => (int) env('KHAVIAR_AUTH_RATE_LIMIT', 10),
    'api_rate_limit' => (int) env('KHAVIAR_API_RATE_LIMIT', 120),
    'search_rate_limit' => (int) env('KHAVIAR_SEARCH_RATE_LIMIT', 30),
];
