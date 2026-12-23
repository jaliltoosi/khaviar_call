<?php

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Http\Resources\ContactResource;
use App\Models\Contact;
use App\Models\User;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;

class ContactController extends Controller
{
    public function index(Request $request): JsonResponse
    {
        $contacts = $request->user()
            ->contacts()
            ->with('contactUser.presence')
            ->orderBy('id')
            ->get();

        return response()->json(['data' => ContactResource::collection($contacts)]);
    }

    public function store(Request $request): JsonResponse
    {
        $data = $request->validate([
            'user_uuid' => ['required', 'uuid'],
            'alias' => ['nullable', 'string', 'max:80'],
        ]);

        $me = $request->user();
        $target = User::query()->where('user_uuid', strtolower($data['user_uuid']))->first();
        if ($target === null) {
            return response()->json(['message' => 'User not found.'], 404);
        }
        if ($target->id === $me->id) {
            return response()->json(['message' => 'You cannot add yourself as a contact.'], 422);
        }
        if ($me->isBlockedWith($target)) {
            return response()->json(['message' => 'Cannot add this user.'], 403);
        }

        $contact = Contact::query()->firstOrCreate(
            ['user_id' => $me->id, 'contact_user_id' => $target->id],
            ['alias' => $data['alias'] ?? null]
        );

        if (array_key_exists('alias', $data) && $contact->alias !== $data['alias']) {
            $contact->forceFill(['alias' => $data['alias']])->save();
        }

        $contact->load('contactUser.presence');

        return response()->json(['contact' => new ContactResource($contact)], 201);
    }

    public function update(Request $request, string $userUuid): JsonResponse
    {
        $data = $request->validate([
            'alias' => ['nullable', 'string', 'max:80'],
        ]);

        $me = $request->user();
        $target = User::query()->where('user_uuid', strtolower($userUuid))->first();
        if ($target === null) {
            return response()->json(['message' => 'Contact not found.'], 404);
        }

        $contact = $me->contacts()->where('contact_user_id', $target->id)->first();
        if ($contact === null) {
            return response()->json(['message' => 'Contact not found.'], 404);
        }

        $contact->forceFill(['alias' => $data['alias'] ?? null])->save();
        $contact->load('contactUser.presence');

        return response()->json(['contact' => new ContactResource($contact)]);
    }

    public function destroy(Request $request, string $userUuid): JsonResponse
    {
        $me = $request->user();
        $target = User::query()->where('user_uuid', strtolower($userUuid))->first();
        if ($target === null) {
            return response()->json(['message' => 'Contact not found.'], 404);
        }

        $deleted = $me->contacts()->where('contact_user_id', $target->id)->delete();
        if ($deleted === 0) {
            return response()->json(['message' => 'Contact not found.'], 404);
        }

        return response()->json(['message' => 'Contact removed.']);
    }
}
