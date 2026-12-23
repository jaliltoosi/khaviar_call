<?php

namespace App\Http\Controllers\Api\V1;

use App\Http\Controllers\Controller;
use App\Http\Resources\DeviceResource;
use App\Services\DeviceService;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;

class DeviceController extends Controller
{
    public function __construct(private readonly DeviceService $devices) {}

    public function index(Request $request): JsonResponse
    {
        $user = $request->user();
        $tokenUuid = $this->devices->tokenDeviceUuid($user->currentAccessToken());

        $devices = $user->devices()->with('presence')->orderBy('id')->get();
        foreach ($devices as $device) {
            $device->setAttribute('is_current', $device->device_uuid === $tokenUuid);
        }

        return response()->json(['data' => DeviceResource::collection($devices)]);
    }

    public function update(Request $request, string $deviceUuid): JsonResponse
    {
        $data = $request->validate([
            'name' => ['required', 'string', 'max:80'],
        ]);

        $user = $request->user();
        $device = $user->devices()->where('device_uuid', strtolower($deviceUuid))->first();
        if ($device === null) {
            return response()->json(['message' => 'Device not found.'], 404);
        }

        $name = trim((string) preg_replace('/[\x00-\x1F\x7F]/u', '', $data['name']));
        $device->forceFill(['name' => $name !== '' ? mb_substr($name, 0, 80) : 'Device'])->save();
        $device->load('presence');
        $device->setAttribute(
            'is_current',
            $device->device_uuid === $this->devices->tokenDeviceUuid($user->currentAccessToken())
        );

        return response()->json(['device' => new DeviceResource($device)]);
    }

    public function destroy(Request $request, string $deviceUuid): JsonResponse
    {
        $user = $request->user();
        $device = $user->devices()->where('device_uuid', strtolower($deviceUuid))->first();
        if ($device === null) {
            return response()->json(['message' => 'Device not found.'], 404);
        }

        $this->devices->revoke($user, $device);

        return response()->json(['message' => 'Device revoked.']);
    }
}
