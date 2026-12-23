<?php

namespace App\Http\Resources;

use Illuminate\Http\Request;
use Illuminate\Http\Resources\Json\JsonResource;

class UserResource extends JsonResource
{
    public function toArray(Request $request): array
    {
        $viewer = $request->user();

        return [
            'uuid' => $this->user_uuid,
            'username' => $this->username,
            'display_name' => $this->display_name,
            'email' => $this->when($viewer !== null && $viewer->id === $this->id, $this->email),
            'presence' => [
                'status' => $this->isOnline() ? 'online' : 'offline',
                'last_seen_at' => optional($this->last_seen_at)->toIso8601String(),
            ],
            'created_at' => optional($this->created_at)->toIso8601String(),
        ];
    }
}
