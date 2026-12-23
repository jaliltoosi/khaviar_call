<?php

namespace App\Services;

use App\Models\Device;
use App\Models\Presence;
use App\Models\User;
use Illuminate\Validation\ValidationException;

class DeviceService
{
    /**
     * Registers a new device for the user or reactivates an existing one.
     * A device_uuid belongs to exactly one account.
     */
    public function register(User $user, array $data): Device
    {
        $uuid = strtolower((string) $data['device_uuid']);
        $device = Device::query()->where('device_uuid', $uuid)->first();

        if ($device !== null && $device->user_id !== $user->id) {
            throw ValidationException::withMessages([
                'device.device_uuid' => ['This device is already registered to another account.'],
            ]);
        }

        if ($device === null) {
            $activeCount = $user->devices()->whereNull('revoked_at')->count();
            $limit = (int) config('khaviar.max_devices_per_user', 10);
            if ($activeCount >= $limit) {
                throw ValidationException::withMessages([
                    'device' => ['Too many active devices for this account. Remove a device first.'],
                ]);
            }
            $device = new Device([
                'user_id' => $user->id,
                'device_uuid' => $uuid,
            ]);
        }

        $device->fill([
            'name' => $data['name'],
            'platform' => $data['platform'] ?? 'android',
            'public_key' => $data['public_key'] ?? null,
            'revoked_at' => null,
            'last_seen_at' => now(),
        ]);
        $device->save();

        $this->markOnline($user, $device);

        return $device;
    }

    public function markOnline(User $user, Device $device, ?string $connectionId = null): Presence
    {
        $now = now();
        $presence = Presence::query()->updateOrCreate(
            ['device_id' => $device->id],
            [
                'user_id' => $user->id,
                'status' => 'online',
                'connection_id' => $connectionId,
                'last_seen_at' => $now,
            ]
        );

        $device->forceFill(['last_seen_at' => $now])->save();
        $user->forceFill(['last_seen_at' => $now])->save();

        return $presence;
    }

    public function markOffline(Device $device): void
    {
        Presence::query()
            ->where('device_id', $device->id)
            ->update(['status' => 'offline', 'last_seen_at' => now()]);
    }

    /** Revokes a device and all of its tokens, and marks it offline. */
    public function revoke(User $user, Device $device): void
    {
        $device->forceFill(['revoked_at' => now()])->save();
        $this->markOffline($device);
        $user->tokens()->where('name', 'device:'.$device->device_uuid)->delete();
    }

    public function issueToken(User $user, Device $device): string
    {
        return $user->createToken('device:'.$device->device_uuid)->plainTextToken;
    }

    /** Device UUID encoded in the current Sanctum token name, if any. */
    public function tokenDeviceUuid(?object $token): ?string
    {
        $name = $token?->name;
        if (! is_string($name) || ! str_starts_with($name, 'device:')) {
            return null;
        }

        return substr($name, 7);
    }
}
