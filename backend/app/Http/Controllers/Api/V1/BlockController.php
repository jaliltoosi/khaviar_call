<?php

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Http\Resources\BlockedUserResource;
use App\Http\Resources\UserResource;
use App\Models\BlockedUser;
use App\Models\Contact;
use App\Models\User;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;

class BlockController extends Controller
{
    public function index(Request $request): JsonResponse
    {
        $blocks = $request->user()
            ->blockedUsers()
            ->with('blockedUser.presence')
            ->orderBy('id')
            ->get();

        return response()->json(['data' => BlockedUserResource::collection($blocks)]);
    }

    public function store(Request $request): JsonResponse
    {
        $data = $request->validate([
            'user_uuid' => ['required', 'uuid'],
        ]);

        $me = $request->user();
        $target = User::query()->where('user_uuid', strtolower($data['user_uuid']))->first();
        if ($target === null) {
            return response()->json(['message' => 'User not found.'], 404);
        }
        if ($target->id === $me->id) {
            return response()->json(['message' => 'You cannot block yourself.'], 422);
        }

        $block = DB::transaction(function () use ($me, $target) {
            $block = BlockedUser::query()->firstOrCreate([
                'user_id' => $me->id,
                'blocked_user_id' => $target->id,
            ]);

            // Blocking also removes the contact relationship in both directions.
            Contact::query()
                ->where(function ($query) use ($me, $target) {
                    $query->where('user_id', $me->id)->where('contact_user_id', $target->id);
                })
                ->orWhere(function ($query) use ($me, $target) {
                    $query->where('user_id', $target->id)->where('contact_user_id', $me->id);
                })
                ->delete();

            return $block;
        });

        $block->load('blockedUser.presence');

        return response()->json([
            'message' => 'User blocked.',
            'block' => new BlockedUserResource($block),
        ], 201);
    }

    public function destroy(Request $request, string $userUuid): JsonResponse
    {
        $me = $request->user();
        $target = User::query()->where('user_uuid', strtolower($userUuid))->first();
        if ($target === null) {
            return response()->json(['message' => 'Block not found.'], 404);
        }

        $deleted = $me->blockedUsers()->where('blocked_user_id', $target->id)->delete();
        if ($deleted === 0) {
            return response()->json(['message' => 'Block not found.'], 404);
        }

        return response()->json(['message' => 'User unblocked.']);
    }
}
