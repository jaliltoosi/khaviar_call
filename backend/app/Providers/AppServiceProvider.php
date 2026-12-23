<?php

namespace App\Providers;

use Illuminate\Cache\RateLimiting\Limit;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\RateLimiter;
use Illuminate\Support\ServiceProvider;

class AppServiceProvider extends ServiceProvider
{
    /**
     * Register any application services.
     */
    public function register(): void
    {
        //
    }

    /**
     * Bootstrap any application services.
     */
    public function boot(): void
    {
        RateLimiter::for('auth', function (Request $request) {
            return Limit::perMinute((int) config('khaviar.auth_rate_limit', 10))
                ->by('auth:'.$request->ip());
        });

        RateLimiter::for('api', function (Request $request) {
            $key = $request->user()?->id !== null ? 'user:'.$request->user()->id : 'ip:'.$request->ip();

            return Limit::perMinute((int) config('khaviar.api_rate_limit', 120))->by($key);
        });

        RateLimiter::for('search', function (Request $request) {
            $key = $request->user()?->id !== null ? 'user:'.$request->user()->id : 'ip:'.$request->ip();

            return Limit::perMinute((int) config('khaviar.search_rate_limit', 30))->by('search:'.$key);
        });
    }
}
