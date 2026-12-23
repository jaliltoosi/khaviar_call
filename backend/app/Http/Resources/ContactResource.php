<?php

namespace App\Http\Resources;

use Illuminate\Http\Request;
use Illuminate\Http\Resources\Json\JsonResource;

class ContactResource extends JsonResource
{
    public function toArray(Request $request): array
    {
        return [
            'alias' => $this->alias,
            'added_at' => optional($this->created_at)->toIso8601String(),
            'user' => new UserResource($this->whenLoaded('contactUser')),
        ];
    }
}
