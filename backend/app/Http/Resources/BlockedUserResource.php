<?php

namespace App\Http\Resources;

use Illuminate\Http\Request;
use Illuminate\Http\Resources\Json\JsonResource;

class BlockedUserResource extends JsonResource
{
    public function toArray(Request $request): array
    {
        return [
            'blocked_at' => optional($this->created_at)->toIso8601String(),
            'user' => new UserResource($this->whenLoaded('blockedUser')),
        ];
    }
}
