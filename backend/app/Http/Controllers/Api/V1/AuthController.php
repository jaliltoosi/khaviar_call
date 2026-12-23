<?php

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Http\Resources\DeviceResource;
use App\Http\Resources\UserResource;
use App\Models\User;
use App\Services\DeviceService;
use App\Services\RecoveryCodeService;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Hash;
use Illuminate\Support\Str;
use Illuminate\Validation\Rule;
use Illuminate\Validation\ValidationException;

class AuthController extends Controller
{
    public function __construct(
        private readonly DeviceService $devices,
        private readonly RecoveryCodeService $recovery,
    ) {}

    public function register(Request $request): JsonResponse
    {
        $request->merge([
            'username' => strtolower(trim((string) $request->input('username'))),
            'display_name' => $this->cleanDisplayName($request->input('display_name')),
            'email' => $request->filled('email') ? strtolower(trim((string) $request->input('email'))) : null,
        ]);

        $data = $request->validate(array_merge([
            'username' => ['required', 'string', 'regex:/^[a-z0-9_]{3,20}$/', Rule::unique('users', 'username')],
            'display_name' => ['nullable', 'string', 'max:32'],
            'email' => ['nullable', 'email', 'max:255', Rule::unique('users', 'email')],
            'password' => ['required', 'string', 'min:8', 'max:128', 'confirmed'],
        ], $this->deviceRules()));

        $result = DB::transaction(function () use ($data) {
            $user = User::create([
                'username' => $data['username'],
                'display_name' => $data['display_name'] ?: $data['username'],
                'email' => $data['email'] ?? null,
                'password' => $data['password'],
            ]);

            $recoveryCodes = $this->recovery->generate($user);
            $device = $this->devices->register($user, $this->normalizeDevice($data['device']));
            $token = $this->devices->issueToken($user, $device);

            return compact('user', 'device', 'token', 'recoveryCodes');
        });

        $result['device']->setAttribute('is_current', true);

        return response()->json([
            'user' => new UserResource($result['user']->load('presence')),
            'device' => new DeviceResource($result['device']->load('presence')),
            'token' => $result['token'],
            'token_type' => 'Bearer',
            'recovery_codes' => $result['recoveryCodes'],
        ], 201);
    }

    public function login(Request $request): JsonResponse
    {
        $request->merge([
            'identifier' => strtolower(trim((string) $request->input('identifier'))),
        ]);

        $data = $request->validate(array_merge([
            'identifier' => ['required', 'string', 'max:64'],
            'password' => ['required', 'string', 'max:128'],
        ], $this->deviceRules()));

        $identifier = $data['identifier'];
        $user = User::query()
            ->where('username', $identifier)
            ->when(Str::isUuid($identifier), fn ($query) => $query->orWhere('user_uuid', $identifier))
            ->first();

        if ($user === null || ! Hash::check($data['password'], $user->password)) {
            throw ValidationException::withMessages([
                'identifier' => ['The provided credentials are incorrect.'],
            ]);
        }

        $device = DB::transaction(function () use ($user, $data) {
            $device = $this->devices->register($user, $this->normalizeDevice($data['device']));
            $token = $this->devices->issueToken($user, $device);

            return [$device, $token];
        });

        [$device, $token] = $device;
        $device->setAttribute('is_current', true);

        return response()->json([
            'user' => new UserResource($user->fresh()->load('presence')),
            'device' => new DeviceResource($device->load('presence')),
            'token' => $token,
            'token_type' => 'Bearer',
        ]);
    }

    public function logout(Request $request): JsonResponse
    {
        $user = $request->user();
        $token = $user->currentAccessToken();
        $deviceUuid = $this->devices->tokenDeviceUuid($token);

        if ($deviceUuid !== null) {
            $device = $user->devices()->where('device_uuid', $deviceUuid)->first();
            if ($device !== null) {
                $this->devices->markOffline($device);
            }
        }

        if ($token !== null && method_exists($token, 'delete')) {
            $token->delete();
        }

        return response()->json(['message' => 'Logged out.']);
    }

    public function me(Request $request): JsonResponse
    {
        $user = $request->user();
        $tokenUuid = $this->devices->tokenDeviceUuid($user->currentAccessToken());

        $devices = $user->devices()->with('presence')->orderBy('id')->get();
        foreach ($devices as $device) {
            $device->setAttribute('is_current', $device->device_uuid === $tokenUuid);
        }

        return response()->json([
            'user' => new UserResource($user->load('presence')),
            'devices' => DeviceResource::collection($devices),
        ]);
    }

    public function recover(Request $request): JsonResponse
    {
        $request->merge([
            'username' => strtolower(trim((string) $request->input('username'))),
        ]);

        $data = $request->validate(array_merge([
            'username' => ['required', 'string', 'max:64'],
            'recovery_code' => ['required', 'string', 'max:64'],
            'password' => ['required', 'string', 'min:8', 'max:128', 'confirmed'],
        ], $this->deviceRules()));

        $user = User::query()->where('username', $data['username'])->first();
        if ($user === null || ! $this->recovery->consume($user, $data['recovery_code'])) {
            throw ValidationException::withMessages([
                'recovery_code' => ['Invalid username or recovery code.'],
            ]);
        }

        $result = DB::transaction(function () use ($user, $data) {
            $user->forceFill(['password' => $data['password']])->save();
            $user->tokens()->delete();
            foreach ($user->devices()->get() as $existing) {
                $this->devices->revoke($user, $existing);
            }

            $recoveryCodes = $this->recovery->generate($user);
            $device = $this->devices->register($user->fresh(), $this->normalizeDevice($data['device']));
            $token = $this->devices->issueToken($user, $device);

            return compact('user', 'device', 'token', 'recoveryCodes');
        });

        $result['device']->setAttribute('is_current', true);

        return response()->json([
            'user' => new UserResource($result['user']->fresh()->load('presence')),
            'device' => new DeviceResource($result['device']->load('presence')),
            'token' => $result['token'],
            'token_type' => 'Bearer',
            'recovery_codes' => $result['recoveryCodes'],
        ]);
    }

    public function regenerateRecoveryCodes(Request $request): JsonResponse
    {
        $data = $request->validate([
            'password' => ['required', 'string', 'max:128'],
        ]);

        $user = $request->user();
        if (! Hash::check($data['password'], $user->password)) {
            throw ValidationException::withMessages([
                'password' => ['The password is incorrect.'],
            ]);
        }

        $codes = DB::transaction(fn () => $this->recovery->generate($user));

        return response()->json(['recovery_codes' => $codes]);
    }

    private function cleanDisplayName(mixed $raw): ?string
    {
        if ($raw === null) {
            return null;
        }
        $clean = trim((string) preg_replace('/[\x00-\x1F\x7F]/u', '', (string) $raw));
        $clean = mb_substr($clean, 0, 32);

        return $clean === '' ? null : $clean;
    }

    private function normalizeDevice(array $device): array
    {
        $name = trim((string) preg_replace('/[\x00-\x1F\x7F]/u', '', (string) ($device['name'] ?? '')));
        if ($name === '') {
            $name = 'Device';
        }

        return [
            'device_uuid' => strtolower((string) $device['device_uuid']),
            'name' => mb_substr($name, 0, 80),
            'platform' => $device['platform'] ?? 'android',
            'public_key' => $device['public_key'] ?? null,
        ];
    }

    /** @return array<string, array<int, mixed>> */
    private function deviceRules(): array
    {
        return [
            'device' => ['required', 'array'],
            'device.device_uuid' => ['required', 'uuid'],
            'device.name' => ['required', 'string', 'max:80'],
            'device.platform' => ['nullable', 'string', Rule::in(['android', 'ios', 'web', 'desktop', 'other'])],
            'device.public_key' => ['nullable', 'string', 'max:4096'],
        ];
    }
}
