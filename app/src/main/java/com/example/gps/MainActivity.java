package com.example.gps;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.MediaScannerConnection;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.view.MotionEvent;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.navigationrail.NavigationRailView;

import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.events.MapListener;
import org.osmdroid.events.ScrollEvent;
import org.osmdroid.events.ZoomEvent;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Marker;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements LocationListener {

    private static final String TAG = "GPSA";
    private static final int REQUEST_LOCATION_PERMISSIONS = 100;
    private static final int REQUEST_STORAGE_PERMISSION = 101;

    private final String[] locationPermissions = {
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
    };

    private SwipeRefreshLayout swipeRefreshLayout;
    private TextView bestProviderText;
    private TextView longitudeText;
    private TextView latitudeText;
    private TextView archivalDataText;
    private TextView gpsStatusText;
    private TextView netStatusText;
    private TextView weatherText;

    private LocationManager locationManager;
    private Location currentLocation;
    private double latitudeD;
    private double longitudeD;

    private MapView map;
    private MapController mapController;
    private Marker positionMarker;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private long lastWeatherFetchTime = 0L;
    private Location lastWeatherLocation;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Context ctx = getApplicationContext();
        SharedPreferences osmPrefs = getSharedPreferences("osmdroid", MODE_PRIVATE);
        Configuration.getInstance().load(ctx, osmPrefs);
        Configuration.getInstance().setUserAgentValue(getPackageName());

        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        swipeRefreshLayout = findViewById(R.id.swipe_refresh);
        bestProviderText = findViewById(R.id.tv_best_provider);
        longitudeText = findViewById(R.id.tv_longitude);
        latitudeText = findViewById(R.id.tv_latitude);
        archivalDataText = findViewById(R.id.tv_archival_data);
        gpsStatusText = findViewById(R.id.tv_gps_status);
        netStatusText = findViewById(R.id.tv_net_status);
        weatherText = findViewById(R.id.tv_weather);
        map = findViewById(R.id.map_view);

        initMap();
        initNavigationRail();

        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

        swipeRefreshLayout.setColorSchemeColors(Color.BLUE, Color.rgb(0, 150, 0), Color.YELLOW);
        swipeRefreshLayout.setOnRefreshListener(() -> {
            updateConnectionStatus();
            if (hasLocationPermission()) {
                startLocationUpdates();
            }
            if (currentLocation != null) {
                fetchWeatherSummary(currentLocation.getLatitude(), currentLocation.getLongitude(), true);
            }
            swipeRefreshLayout.setRefreshing(false);
        });

        updateConnectionStatus();
        initLocation();
    }

    private void initNavigationRail() {
        NavigationRailView navigationRail = findViewById(R.id.navigation_rail);
        navigationRail.setOnItemSelectedListener(item -> {
            handleNavigationAction(item.getItemId());
            return true;
        });
        navigationRail.setOnItemReselectedListener(item -> handleNavigationAction(item.getItemId()));
    }

    private void handleNavigationAction(int itemId) {
        if (itemId == R.id.action_sms) {
            sendCoordinatesBySms();
        } else if (itemId == R.id.action_save_map) {
            saveMapImage();
        } else if (itemId == R.id.action_share) {
            shareCoordinates();
        } else if (itemId == R.id.action_weather) {
            openWeatherActivity();
        }
    }

    private void openWeatherActivity() {
        Intent intent = new Intent(this, MyWeather.class);
        if (currentLocation != null) {
            intent.putExtra(MyWeather.EXTRA_LAT, latitudeD);
            intent.putExtra(MyWeather.EXTRA_LON, longitudeD);
            fetchWeatherSummary(latitudeD, longitudeD, true);
        }
        startActivity(intent);
    }

    private void fetchWeatherSummary(double lat, double lon, boolean force) {
        if (!isNetworkAvailable()) {
            weatherText.setText("Pogoda: brak połączenia z internetem");
            return;
        }

        long now = System.currentTimeMillis();
        if (!force && lastWeatherLocation != null && (now - lastWeatherFetchTime) < 5 * 60 * 1000L) {
            float[] dist = new float[1];
            Location.distanceBetween(lastWeatherLocation.getLatitude(), lastWeatherLocation.getLongitude(), lat, lon, dist);
            if (dist[0] < 1000f) {
                return;
            }
        }

        lastWeatherFetchTime = now;
        Location locCopy = new Location("weather");
        locCopy.setLatitude(lat);
        locCopy.setLongitude(lon);
        lastWeatherLocation = locCopy;

        weatherText.setText("Pogoda: pobieranie...");
        ioExecutor.execute(() -> {
            String url = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.5f&longitude=%.5f&current=temperature_2m,wind_speed_10m,weather_code&timezone=auto",
                    lat, lon
            );
            String response = HttpRequest.executeGet(url);
            if (response == null) {
                runOnUiThread(() -> weatherText.setText("Pogoda: błąd pobierania"));
                return;
            }
            try {
                JSONObject json = new JSONObject(response);
                JSONObject current = json.getJSONObject("current");
                double temp = current.getDouble("temperature_2m");
                double wind = current.getDouble("wind_speed_10m");
                int code = current.getInt("weather_code");
                String desc = HttpRequest.describeWeatherCode(code);
                String summary = String.format(Locale.US, "Pogoda: %.1f°C, %s (wiatr %.1f km/h)", temp, desc, wind);
                runOnUiThread(() -> weatherText.setText(summary));
            } catch (Exception e) {
                Log.e(TAG, "Błąd odczytu skrótu pogody", e);
                runOnUiThread(() -> weatherText.setText("Pogoda: błąd danych"));
            }
        });
    }

    private void sendCoordinatesBySms() {
        if (currentLocation == null) {
            Toast.makeText(this, "Brak danych o lokalizacji do wysłania", Toast.LENGTH_SHORT).show();
            return;
        }
        String message = String.format(Locale.US, "Moje współrzędne: Lat %.6f, Lon %.6f", latitudeD, longitudeD);
        Intent smsIntent = new Intent(Intent.ACTION_SENDTO);
        smsIntent.setData(Uri.parse("smsto:"));
        smsIntent.putExtra("sms_body", message);
        try {
            startActivity(smsIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Nie znaleziono aplikacji do wysyłania SMS", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareCoordinates() {
        if (currentLocation == null) {
            Toast.makeText(this, "Brak danych o lokalizacji do udostępnienia", Toast.LENGTH_SHORT).show();
            return;
        }
        String shareText = String.format(
                Locale.US,
                "Moja lokalizacja:\nSzerokość (Lat): %.6f\nDługość (Lon): %.6f\nhttps://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=15/%.6f/%.6f",
                latitudeD, longitudeD, latitudeD, longitudeD, latitudeD, longitudeD
        );
        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType("text/plain");
        sendIntent.putExtra(Intent.EXTRA_TEXT, shareText);
        startActivity(Intent.createChooser(sendIntent, "Udostępnij wyniki"));
    }

    private void saveMapImage() {
        if (map == null || map.getWidth() <= 0 || map.getHeight() <= 0) {
            Toast.makeText(this, "Mapa nie jest jeszcze gotowa", Toast.LENGTH_SHORT).show();
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE_PERMISSION);
                return;
            }
        }

        Bitmap bitmap = Bitmap.createBitmap(map.getWidth(), map.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        map.draw(canvas);

        String fileName = "mapa_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";

        ioExecutor.execute(() -> {
            boolean saved = writeBitmapToPictures(bitmap, fileName);
            runOnUiThread(() -> {
                if (saved) {
                    Toast.makeText(this, "Zapisano zdjęcie mapy w Pictures", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Nie udało się zapisać zdjęcia mapy", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private boolean writeBitmapToPictures(Bitmap bitmap, String fileName) {
        boolean saved = false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver resolver = getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
                values.put(MediaStore.Images.Media.IS_PENDING, 1);

                Uri imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (imageUri != null) {
                    try (OutputStream out = resolver.openOutputStream(imageUri)) {
                        if (out != null) {
                            saved = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                        }
                    }
                    values.clear();
                    values.put(MediaStore.Images.Media.IS_PENDING, 0);
                    resolver.update(imageUri, values, null, null);
                }
            } else {
                File picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
                if (!picturesDir.exists() && !picturesDir.mkdirs()) {
                    return false;
                }
                File imageFile = new File(picturesDir, fileName);
                try (FileOutputStream out = new FileOutputStream(imageFile)) {
                    saved = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                }
                if (saved) {
                    MediaScannerConnection.scanFile(this, new String[]{imageFile.getAbsolutePath()}, new String[]{"image/png"}, null);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Błąd podczas zapisu zdjęcia mapy", e);
        } finally {
            bitmap.recycle();
        }
        return saved;
    }

    @SuppressLint("ClickableViewAccessibility")
    private void initMap() {
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT);
        map.setMultiTouchControls(true);

        mapController = (MapController) map.getController();
        mapController.setZoom(12.0);
        mapController.setCenter(new GeoPoint(54.3520, 18.6466));

        map.getOverlays().add(new CopyrightOverlay(this));

        map.addMapListener(new MapListener() {
            @Override
            public boolean onScroll(ScrollEvent event) {
                Log.i(TAG, "onScroll()");
                return false;
            }

            @Override
            public boolean onZoom(ZoomEvent event) {
                Log.i(TAG, "onZoom()");
                return false;
            }
        });

        // Zapobiega przechwytywaniu gestu przesuwania mapy przez SwipeRefreshLayout
        map.setOnTouchListener((v, event) -> {
            int action = event.getAction();
            if (action == MotionEvent.ACTION_DOWN) {
                swipeRefreshLayout.requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                swipeRefreshLayout.requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
    }

    public void addMarkerToMap(GeoPoint center) {
        if (positionMarker != null) {
            map.getOverlays().remove(positionMarker);
        }
        positionMarker = new Marker(map);
        positionMarker.setPosition(center);
        positionMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        positionMarker.setIcon(ContextCompat.getDrawable(this, R.drawable.ic_marker_red));
        positionMarker.setTitle("Moja pozycja");

        map.getOverlays().add(positionMarker);
        map.invalidate();
    }

    private boolean hasLocationPermission() {
        return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void initLocation() {
        if (!hasLocationPermission()) {
            ActivityCompat.requestPermissions(this, locationPermissions, REQUEST_LOCATION_PERMISSIONS);
            return;
        }
        startLocationUpdates();
    }

    private void startLocationUpdates() {
        if (locationManager == null || !hasLocationPermission()) {
            return;
        }

        Criteria criteria = new Criteria();
        criteria.setAccuracy(Criteria.ACCURACY_FINE);
        String bestProvider = locationManager.getBestProvider(criteria, true);

        if (bestProvider == null) {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                bestProvider = LocationManager.GPS_PROVIDER;
            } else if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                bestProvider = LocationManager.NETWORK_PROVIDER;
            } else if (locationManager.isProviderEnabled(LocationManager.PASSIVE_PROVIDER)) {
                bestProvider = LocationManager.PASSIVE_PROVIDER;
            }
        }

        Log.i(TAG, "Best provider: " + bestProvider);
        bestProviderText.setText(String.format("Best provider: %s", bestProvider != null ? bestProvider : "brak"));

        if (bestProvider != null) {
            try {
                locationManager.removeUpdates(this);
                locationManager.requestLocationUpdates(bestProvider, 1000, 1, this);
                Location lastKnown = locationManager.getLastKnownLocation(bestProvider);
                if (lastKnown == null) {
                    lastKnown = findAnyLastKnownLocation();
                }
                if (lastKnown != null) {
                    updateMap(lastKnown);
                }
            } catch (SecurityException e) {
                Log.e(TAG, "Brak uprawnień do lokalizacji", e);
            }
        }
    }

    private Location findAnyLastKnownLocation() {
        if (locationManager == null || !hasLocationPermission()) {
            return null;
        }
        String[] providers = {
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
        };
        for (String provider : providers) {
            try {
                Location loc = locationManager.getLastKnownLocation(provider);
                if (loc != null) {
                    return loc;
                }
            } catch (SecurityException | IllegalArgumentException ignored) {
            }
        }
        return null;
    }

    private void updateMap(@NonNull Location location) {
        currentLocation = location;
        latitudeD = location.getLatitude();
        longitudeD = location.getLongitude();

        latitudeText.setText(String.format(Locale.US, "Szerokość (Lat): %.6f", latitudeD));
        longitudeText.setText(String.format(Locale.US, "Długość (Lon): %.6f", longitudeD));

        String entry = String.format(Locale.US, "%.6f   :   %.6f\n", latitudeD, longitudeD);
        archivalDataText.append(entry);

        GeoPoint geoPoint = new GeoPoint(latitudeD, longitudeD);
        mapController.setCenter(geoPoint);
        mapController.animateTo(geoPoint);
        addMarkerToMap(geoPoint);

        fetchWeatherSummary(latitudeD, longitudeD, false);
    }

    private void updateConnectionStatus() {
        boolean gpsEnabled = isGpsEnabled();
        if (gpsEnabled) {
            gpsStatusText.setText("GPS ON");
            gpsStatusText.setTextColor(Color.rgb(0, 150, 0));
        } else {
            gpsStatusText.setText("GPS OFF");
            gpsStatusText.setTextColor(Color.RED);
        }

        boolean networkAvailable = isNetworkAvailable();
        if (networkAvailable) {
            netStatusText.setText("Internet ON");
            netStatusText.setTextColor(Color.rgb(0, 150, 0));
        } else {
            netStatusText.setText("Brak internetu");
            netStatusText.setTextColor(Color.RED);
        }
    }

    private boolean isGpsEnabled() {
        return locationManager != null && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
    }

    private boolean isNetworkAvailable() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        Network activeNetwork = cm.getActiveNetwork();
        if (activeNetwork == null) {
            return false;
        }
        NetworkCapabilities capabilities = cm.getNetworkCapabilities(activeNetwork);
        return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    @Override
    public void onLocationChanged(@NonNull Location location) {
        updateMap(location);
        Toast.makeText(this, "Lokalizacja zaktualizowana", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onProviderEnabled(@NonNull String provider) {
        updateConnectionStatus();
        if (hasLocationPermission()) {
            startLocationUpdates();
        }
    }

    @Override
    public void onProviderDisabled(@NonNull String provider) {
        updateConnectionStatus();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_LOCATION_PERMISSIONS) {
            boolean granted = false;
            for (int i = 0; i < permissions.length && i < grantResults.length; i++) {
                if ((Manifest.permission.ACCESS_FINE_LOCATION.equals(permissions[i])
                        || Manifest.permission.ACCESS_COARSE_LOCATION.equals(permissions[i]))
                        && grantResults[i] == PackageManager.PERMISSION_GRANTED) {
                    granted = true;
                    Log.d(TAG, "Przyznano uprawnienie: " + permissions[i]);
                }
            }

            if (granted) {
                Toast.makeText(this, "Przyznano dostęp do lokalizacji", Toast.LENGTH_SHORT).show();
                updateConnectionStatus();
                startLocationUpdates();
            } else {
                Log.d(TAG, "Odmówiono dostępu do lokalizacji");
                Toast.makeText(this, "Brak uprawnień do lokalizacji", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQUEST_STORAGE_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                saveMapImage();
            } else {
                Toast.makeText(this, "Brak uprawnień do zapisu na karcie", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (map != null) {
            map.onResume();
        }
        updateConnectionStatus();
        if (hasLocationPermission()) {
            startLocationUpdates();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (map != null) {
            map.onPause();
        }
        if (locationManager != null) {
            locationManager.removeUpdates(this);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ioExecutor.shutdownNow();
    }
}
