package com.ren.worldflighttracker.domain.geo

import com.ren.worldflighttracker.domain.model.GeoPoint

/**
 * Built-in coastline polygons for major continents and island chains so the world radar map
 * renders immediately at 60fps both online and offline without external native SDK dependencies.
 */
object WorldMapVectorData {

    val landPolygons: List<List<GeoPoint>> = listOf(
        // Honshu (Japan)
        listOf(
            GeoPoint(41.5, 140.9), GeoPoint(39.7, 142.0), GeoPoint(38.3, 141.5),
            GeoPoint(35.7, 140.8), GeoPoint(35.0, 139.8), GeoPoint(34.6, 138.2),
            GeoPoint(34.7, 136.9), GeoPoint(33.5, 135.8), GeoPoint(34.4, 135.1),
            GeoPoint(34.4, 133.2), GeoPoint(33.9, 130.9), GeoPoint(34.5, 131.4),
            GeoPoint(35.6, 133.3), GeoPoint(35.7, 136.0), GeoPoint(37.5, 137.3),
            GeoPoint(37.9, 139.0), GeoPoint(40.0, 139.7), GeoPoint(41.2, 140.3)
        ),
        // Hokkaido (Japan)
        listOf(
            GeoPoint(45.5, 141.9), GeoPoint(44.3, 145.3), GeoPoint(43.3, 145.8),
            GeoPoint(42.0, 143.2), GeoPoint(42.3, 141.0), GeoPoint(41.5, 140.1),
            GeoPoint(43.3, 140.4), GeoPoint(44.8, 141.6)
        ),
        // Kyushu (Japan)
        listOf(
            GeoPoint(33.9, 130.9), GeoPoint(33.5, 131.7), GeoPoint(31.4, 131.4),
            GeoPoint(31.0, 130.6), GeoPoint(32.5, 130.1), GeoPoint(33.2, 129.6),
            GeoPoint(33.8, 130.4)
        ),
        // Shikoku (Japan)
        listOf(
            GeoPoint(34.3, 134.6), GeoPoint(33.3, 134.2), GeoPoint(32.8, 132.9),
            GeoPoint(33.9, 132.7), GeoPoint(34.3, 133.8)
        ),
        // Taiwan
        listOf(
            GeoPoint(25.3, 121.6), GeoPoint(24.0, 121.6), GeoPoint(21.9, 120.8),
            GeoPoint(23.1, 120.1), GeoPoint(24.8, 120.9)
        ),
        // Philippines (Luzon + Mindanao simplified)
        listOf(
            GeoPoint(18.5, 121.5), GeoPoint(16.0, 122.0), GeoPoint(13.0, 124.0),
            GeoPoint(13.5, 121.0), GeoPoint(16.2, 119.9)
        ),
        listOf(
            GeoPoint(9.8, 125.5), GeoPoint(6.2, 126.2), GeoPoint(6.0, 124.2),
            GeoPoint(7.5, 122.1), GeoPoint(8.7, 123.4)
        ),
        // Great Britain & Ireland
        listOf(
            GeoPoint(58.6, -3.1), GeoPoint(57.5, -1.8), GeoPoint(53.5, 0.1),
            GeoPoint(51.4, 1.4), GeoPoint(50.0, -5.2), GeoPoint(51.6, -5.1),
            GeoPoint(53.4, -3.1), GeoPoint(55.0, -5.0), GeoPoint(57.8, -5.6)
        ),
        listOf(
            GeoPoint(55.3, -7.4), GeoPoint(54.5, -5.5), GeoPoint(52.2, -6.4),
            GeoPoint(51.5, -9.8), GeoPoint(53.5, -10.1)
        ),
        // Eurasia (Western Europe -> Scandinavia -> Russia -> Korea -> China -> SE Asia -> India -> Middle East -> Mediterranean)
        listOf(
            GeoPoint(36.1, -5.6), GeoPoint(37.0, -8.9), GeoPoint(43.3, -9.2),
            GeoPoint(43.4, -1.8), GeoPoint(48.4, -4.7), GeoPoint(51.0, 1.8),
            GeoPoint(53.5, 8.1), GeoPoint(57.7, 10.6), GeoPoint(55.4, 12.8),
            GeoPoint(59.4, 18.1), GeoPoint(65.8, 24.1), GeoPoint(60.0, 30.2),
            GeoPoint(54.7, 20.5), GeoPoint(58.5, 8.8), GeoPoint(62.5, 6.1),
            GeoPoint(70.0, 20.0), GeoPoint(71.1, 27.8), GeoPoint(68.9, 33.1),
            GeoPoint(69.5, 60.0), GeoPoint(73.5, 80.5), GeoPoint(77.5, 104.0),
            GeoPoint(73.0, 130.0), GeoPoint(70.5, 160.0), GeoPoint(66.0, 179.0),
            GeoPoint(60.0, 165.0), GeoPoint(51.5, 156.8), GeoPoint(59.5, 150.8),
            GeoPoint(54.0, 138.5), GeoPoint(43.1, 131.9), GeoPoint(38.0, 128.8),
            GeoPoint(35.1, 129.0), GeoPoint(34.8, 126.4), GeoPoint(37.5, 126.6),
            GeoPoint(39.9, 124.3), GeoPoint(38.9, 121.6), GeoPoint(39.0, 117.8),
            GeoPoint(36.0, 120.4), GeoPoint(31.2, 121.9), GeoPoint(24.5, 118.1),
            GeoPoint(22.3, 114.2), GeoPoint(20.2, 110.2), GeoPoint(21.0, 106.8),
            GeoPoint(16.0, 108.2), GeoPoint(10.4, 107.1), GeoPoint(8.6, 104.8),
            GeoPoint(13.5, 100.6), GeoPoint(7.0, 100.6), GeoPoint(1.3, 103.9),
            GeoPoint(5.4, 100.2), GeoPoint(16.8, 96.2), GeoPoint(22.3, 91.8),
            GeoPoint(21.6, 88.0), GeoPoint(13.1, 80.3), GeoPoint(8.1, 77.5),
            GeoPoint(19.0, 72.8), GeoPoint(24.8, 67.0), GeoPoint(25.3, 60.6),
            GeoPoint(26.6, 56.3), GeoPoint(29.9, 48.5), GeoPoint(25.3, 55.3),
            GeoPoint(22.5, 59.8), GeoPoint(12.8, 45.0), GeoPoint(21.5, 39.2),
            GeoPoint(29.9, 32.5), GeoPoint(31.5, 34.5), GeoPoint(36.8, 36.2),
            GeoPoint(36.9, 30.7), GeoPoint(41.0, 29.0), GeoPoint(38.0, 23.7),
            GeoPoint(40.5, 18.0), GeoPoint(38.1, 15.6), GeoPoint(41.9, 12.5),
            GeoPoint(44.4, 8.9), GeoPoint(43.3, 5.4), GeoPoint(41.4, 2.2)
        ),
        // Sumatra, Java, Borneo
        listOf(
            GeoPoint(5.5, 95.3), GeoPoint(1.0, 102.5), GeoPoint(-5.9, 105.9),
            GeoPoint(-3.5, 101.5), GeoPoint(2.0, 98.0)
        ),
        listOf(
            GeoPoint(-6.1, 106.0), GeoPoint(-7.2, 112.8), GeoPoint(-8.7, 115.2),
            GeoPoint(-8.0, 110.0), GeoPoint(-6.8, 105.5)
        ),
        listOf(
            GeoPoint(6.9, 116.8), GeoPoint(4.2, 117.9), GeoPoint(-1.2, 116.8),
            GeoPoint(-3.5, 114.5), GeoPoint(-2.8, 110.2), GeoPoint(1.6, 110.3)
        ),
        // Africa & Madagascar
        listOf(
            GeoPoint(35.8, -5.8), GeoPoint(37.3, 9.9), GeoPoint(32.9, 13.2),
            GeoPoint(31.2, 29.9), GeoPoint(29.9, 32.5), GeoPoint(11.8, 43.1),
            GeoPoint(11.9, 51.2), GeoPoint(2.0, 45.3), GeoPoint(-4.0, 39.7),
            GeoPoint(-10.5, 40.5), GeoPoint(-19.8, 34.9), GeoPoint(-25.9, 32.6),
            GeoPoint(-33.9, 25.6), GeoPoint(-34.4, 18.5), GeoPoint(-22.9, 14.5),
            GeoPoint(-8.8, 13.2), GeoPoint(0.4, 9.4), GeoPoint(4.0, 9.7),
            GeoPoint(6.4, 3.4), GeoPoint(5.5, -0.2), GeoPoint(4.4, -7.7),
            GeoPoint(8.5, -13.2), GeoPoint(14.7, -17.5), GeoPoint(21.0, -17.0),
            GeoPoint(28.0, -13.0), GeoPoint(33.6, -7.6)
        ),
        listOf(
            GeoPoint(-12.3, 49.3), GeoPoint(-18.1, 49.4), GeoPoint(-25.0, 47.0),
            GeoPoint(-23.4, 43.7), GeoPoint(-15.7, 46.3)
        ),
        // Australia & New Zealand
        listOf(
            GeoPoint(-12.4, 130.8), GeoPoint(-11.0, 142.5), GeoPoint(-16.9, 145.8),
            GeoPoint(-27.5, 153.1), GeoPoint(-33.9, 151.2), GeoPoint(-37.8, 145.0),
            GeoPoint(-38.4, 141.6), GeoPoint(-34.9, 138.6), GeoPoint(-32.0, 132.5),
            GeoPoint(-34.0, 122.0), GeoPoint(-35.0, 117.9), GeoPoint(-32.0, 115.8),
            GeoPoint(-21.9, 114.1), GeoPoint(-18.0, 122.2)
        ),
        listOf(
            GeoPoint(-34.5, 172.7), GeoPoint(-36.8, 174.8), GeoPoint(-37.7, 178.5),
            GeoPoint(-41.3, 174.8), GeoPoint(-39.1, 174.0)
        ),
        listOf(
            GeoPoint(-40.8, 173.0), GeoPoint(-43.5, 172.7), GeoPoint(-46.5, 168.4),
            GeoPoint(-44.6, 167.9)
        ),
        // North America & Greenland
        listOf(
            GeoPoint(71.3, -156.8), GeoPoint(70.0, -140.0), GeoPoint(69.5, -120.0),
            GeoPoint(72.0, -95.0), GeoPoint(64.0, -80.0), GeoPoint(52.0, -79.0),
            GeoPoint(62.0, -74.0), GeoPoint(60.0, -64.5), GeoPoint(52.0, -55.8),
            GeoPoint(46.6, -53.1), GeoPoint(44.6, -63.6), GeoPoint(42.4, -71.0),
            GeoPoint(40.6, -73.8), GeoPoint(36.9, -76.0), GeoPoint(32.1, -80.8),
            GeoPoint(25.8, -80.2), GeoPoint(25.2, -81.1), GeoPoint(30.0, -85.5),
            GeoPoint(29.3, -89.9), GeoPoint(29.5, -94.8), GeoPoint(26.0, -97.2),
            GeoPoint(19.2, -96.1), GeoPoint(21.5, -87.1), GeoPoint(15.8, -88.6),
            GeoPoint(11.0, -83.8), GeoPoint(9.0, -79.5), GeoPoint(14.0, -91.5),
            GeoPoint(16.8, -99.9), GeoPoint(20.6, -105.3), GeoPoint(23.2, -106.4),
            GeoPoint(31.0, -114.7), GeoPoint(22.9, -109.9), GeoPoint(32.7, -117.2),
            GeoPoint(34.0, -118.5), GeoPoint(37.7, -122.5), GeoPoint(47.6, -124.4),
            GeoPoint(49.2, -123.2), GeoPoint(54.3, -130.3), GeoPoint(59.5, -139.7),
            GeoPoint(61.2, -150.0), GeoPoint(55.0, -163.0), GeoPoint(60.5, -165.5),
            GeoPoint(65.6, -168.1)
        ),
        listOf(
            GeoPoint(60.0, -44.0), GeoPoint(66.0, -36.0), GeoPoint(76.0, -20.0),
            GeoPoint(82.5, -35.0), GeoPoint(78.0, -72.0), GeoPoint(69.0, -53.0)
        ),
        // South America
        listOf(
            GeoPoint(9.0, -79.5), GeoPoint(11.0, -74.8), GeoPoint(12.2, -71.2),
            GeoPoint(10.6, -66.9), GeoPoint(8.5, -60.0), GeoPoint(4.9, -52.3),
            GeoPoint(-1.4, -48.5), GeoPoint(-3.7, -38.5), GeoPoint(-8.0, -34.9),
            GeoPoint(-13.0, -38.5), GeoPoint(-22.9, -43.2), GeoPoint(-23.9, -46.3),
            GeoPoint(-30.0, -50.2), GeoPoint(-34.9, -56.2), GeoPoint(-38.0, -57.5),
            GeoPoint(-42.8, -65.0), GeoPoint(-51.6, -69.2), GeoPoint(-54.8, -68.3),
            GeoPoint(-53.1, -70.9), GeoPoint(-45.5, -74.0), GeoPoint(-33.4, -71.6),
            GeoPoint(-23.6, -70.4), GeoPoint(-18.5, -70.3), GeoPoint(-12.0, -77.1),
            GeoPoint(-5.0, -81.1), GeoPoint(-2.2, -80.9), GeoPoint(3.9, -77.1)
        )
    )
}
