<?php

namespace App\Http\Resources;

use Illuminate\Http\Request;
use Illuminate\Http\Resources\Json\JsonResource;

class DeviceResource extends JsonResource
{
    public function toArray(Request $request): array
    {
        return [
            'uuid' => $this->device_uuid,
            'name' => $this->name,
            'platform' => $this->platform,
            'last_seen_at' => optional($this->last_seen_at)->toIso8601String(),
            'revoked_at' => optional($this->revoked_at)->toIso8601String(),
            'is_current' => (bool) ($this->is_current ?? false),
            'presence' => $this->whenLoaded('presence', function () {
                return [
                    'status' => $this->presence?->status ?? 'offline',
                    'last_seen_at' => optional($this->presence?->last_seen_at)->toIso8601String(),
                ];
            }),
        ];
    }
}
