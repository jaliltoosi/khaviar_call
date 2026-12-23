<?php

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Services\DeviceService;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;

class PresenceController extends Controller
{
    public function __construct(private readonly DeviceService $devices) {}

    /**
     * REST presence heartbeat used in phase 2. Phase 3 moves live presence to
     * Redis/WebSocket while keeping the same presence table for last-seen snapshots.
     */
    public function heartbeat(Request $request): JsonResponse
    {
        $data = $request->validate([
            'device_uuid' => ['required', 'uuid'],
        ]);

        $user = $request->user();
        $device = $user->devices()
            ->where('device_uuid', strtolower($data['device_uuid']))
            ->whereNull('revoked_at')
            ->first();

        if ($device === null) {
            return response()->json(['message' => 'Device not found or revoked.'], 404);
        }

        $presence = $this->devices->markOnline($user, $device);

        return response()->json([
            'status' => $presence->status,
            'last_seen_at' => $presence->last_seen_at?->toIso8601String(),
        ]);
    }
}
