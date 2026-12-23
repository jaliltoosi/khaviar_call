<?php

use App\Http\Controllers\Api\V1\AuthController;
use App\Http\Controllers\Api\V1\BlockController;
use App\Http\Controllers\Api\V1\ContactController;
use App\Http\Controllers\Api\V1\DeviceController;
use App\Http\Controllers\Api\V1\PresenceController;
use App\Http\Controllers\Api\V1\UserController;
use Illuminate\Support\Facades\Route;

Route::prefix('v1')->group(function () {
    Route::middleware('throttle:auth')->group(function () {
        Route::post('/auth/register', [AuthController::class, 'register']);
        Route::post('/auth/login', [AuthController::class, 'login']);
        Route::post('/auth/recover', [AuthController::class, 'recover']);
    });

    Route::middleware(['auth:sanctum', 'throttle:api'])->group(function () {
        Route::post('/auth/logout', [AuthController::class, 'logout']);
        Route::post('/auth/recovery-codes', [AuthController::class, 'regenerateRecoveryCodes']);
        Route::get('/me', [AuthController::class, 'me']);

        Route::get('/users/search', [UserController::class, 'search'])->middleware('throttle:search');
        Route::get('/users/{uuid}', [UserController::class, 'show'])->whereUuid('uuid');

        Route::get('/devices', [DeviceController::class, 'index']);
        Route::patch('/devices/{deviceUuid}', [DeviceController::class, 'update'])->whereUuid('deviceUuid');
        Route::delete('/devices/{deviceUuid}', [DeviceController::class, 'destroy'])->whereUuid('deviceUuid');

        Route::get('/contacts', [ContactController::class, 'index']);
        Route::post('/contacts', [ContactController::class, 'store']);
        Route::patch('/contacts/{userUuid}', [ContactController::class, 'update'])->whereUuid('userUuid');
        Route::delete('/contacts/{userUuid}', [ContactController::class, 'destroy'])->whereUuid('userUuid');

        Route::get('/blocks', [BlockController::class, 'index']);
        Route::post('/blocks', [BlockController::class, 'store']);
        Route::delete('/blocks/{userUuid}', [BlockController::class, 'destroy'])->whereUuid('userUuid');

        Route::post('/presence/heartbeat', [PresenceController::class, 'heartbeat']);
    });
});
