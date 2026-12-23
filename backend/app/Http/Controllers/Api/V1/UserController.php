<?php

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Http\Resources\UserResource;
use App\Models\BlockedUser;
use App\Models\User;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Str;

class UserController extends Controller
{
    public function show(Request $request, string $uuid): JsonResponse
    {
        $target = User::query()->with('presence')->where('user_uuid', strtolower($uuid))->first();
        if ($target === null) {
            return response()->json(['message' => 'User not found.'], 404);
        }

        $me = $request->user();
        if ($target->id !== $me->id && $me->isBlockedWith($target)) {
            // Do not reveal whether the account exists to a blocked user.
            return response()->json(['message' => 'User not found.'], 404);
        }

        return response()->json(['user' => new UserResource($target)]);
    }

    public function search(Request $request): JsonResponse
    {
        $q = trim((string) $request->query('q', ''));
        if (mb_strlen($q) < 2) {
            return response()->json(['data' => []]);
        }
        $q = mb_substr($q, 0, 64);
        $me = $request->user();

        if (Str::isUuid(strtolower($q))) {
            $users = User::query()
                ->with('presence')
                ->where('user_uuid', strtolower($q))
                ->where('id', '!=', $me->id)
                ->limit(1)
                ->get();
        } else {
            $like = '%'.$q.'%';
            $users = User::query()
                ->with('presence')
                ->where('id', '!=', $me->id)
                ->where(function ($query) use ($like) {
                    $query->where('username', 'like', $like)
                        ->orWhere('display_name', 'like', $like);
                })
                ->orderBy('username')
                ->limit(20)
                ->get();
        }

        $blockedIds = BlockedUser::query()
            ->where('user_id', $me->id)
            ->pluck('blocked_user_id')
            ->merge(BlockedUser::query()->where('blocked_user_id', $me->id)->pluck('user_id'))
            ->unique();

        $users = $users->reject(fn (User $user) => $blockedIds->contains($user->id))->values();

        return response()->json(['data' => UserResource::collection($users)]);
    }
}
