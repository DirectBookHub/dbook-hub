package com.dbh.northstar.service.provider.amadeus;

import com.amadeus.Amadeus;
import com.amadeus.exceptions.ResponseException;
import com.amadeus.resources.FlightOfferSearch;
import com.amadeus.resources.FlightOfferSearch.SearchSegment;
import com.amadeus.Params;
import com.dbh.proto.Flight;
import com.dbh.proto.FlightSearchQuery;
import com.dbh.proto.FlightSearchRequest;
import com.dbh.proto.FlightSearchResponse;
import com.dbh.proto.FlightSegmentOrBuilder;
import com.dbh.proto.FlightLeg;
import com.dbh.proto.FlightSegment;
import com.dbh.proto.Location;
import com.google.protobuf.Timestamp;

import org.checkerframework.checker.units.qual.g;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Component
public class AmadeusProvider {

    private final Amadeus amadeus;

    public AmadeusProvider(@Value("${flight-search.providers.amadeus.apiKey}") String apiKey,
                           @Value("${flight-search.providers.amadeus.apiSecret}") String apiSecret) {
        this.amadeus = Amadeus.builder(apiKey, apiSecret).build();
    }

    public FlightSearchResponse searchFlights(FlightSearchRequest request) {
        try {
            FlightOfferSearch[] flightOffers = amadeus.shopping.flightOffersSearch.get(
                convertToAmadeusParams(request)
            );

            return convertFromAmadeusResponse(flightOffers);
        } catch (ResponseException e) {
            throw new RuntimeException("Error while searching flights with Amadeus", e);
        }
    }

    public String getFlightDetails(String flightId) {
        throw new UnsupportedOperationException("getFlightDetails method is not implemented using Amadeus SDK");
    }

    private Params convertToAmadeusParams(FlightSearchRequest request) {
        FlightSearchQuery query = request.getQuery();

        Params params = Params.with("originLocationCode", query.getOriginLocations(0).getAirportCode())
                              .and("destinationLocationCode", query.getDestinationLocations(0).getAirportCode())
                              .and("departureDate", query.getDepartureDates(0).toString())
                              .and("adults", query.getNumberOfPassengers());

        // Optional fields
        if (!query.getCabinPreference().isEmpty()) {
            params.and("travelClass", query.getCabinPreference());
        }
        if (!query.getPreferredCarriersList().isEmpty()) {
            params.and("includedAirlineCodes", String.join(",", query.getPreferredCarriersList()));
        }
        if (query.getTripType() == FlightSearchQuery.TripType.ROUND_TRIP) {
            params.and("returnDate", query.getReturnDate().toString());
        }

        return params;
    }

    private FlightSearchResponse convertFromAmadeusResponse(FlightOfferSearch[] flightOffers) {
        FlightSearchResponse.Builder responseBuilder = FlightSearchResponse.newBuilder();

        for (FlightOfferSearch offer : flightOffers) {
            FlightSearchResponse.Flight.Builder flightBuilder = Flight.newBuilder();

            // Map price details
            mapValue(() -> offer.getPrice() != null ? offer.getPrice().getTotal() : null, flightBuilder::setPrice);
            mapValue(() -> offer.getPrice() != null ? offer.getPrice().getCurrency() : null, flightBuilder::setCurrency);

            // Map itinerary details
            for (FlightOfferSearch.Itinerary itinerary : offer.getItineraries()) {
                Itinerary.Builder itineraryBuilder = FlightSearchResponse.Itinerary.newBuilder();

                for (SearchSegment segment : itinerary.getSegments()) {
                    com.dbh.proto.FlightSegment.Builder segmentBuilder = com.dbh.proto.FlightSegment.newBuilder();
                    mapValue(() -> segment.getDeparture() != null ? segment.getDeparture().getIataCode() : null, segmentBuilder::setArrivalLocation);
                    mapValue(() -> segment.getArrival() != null ? segment.getArrival().getIataCode() : null, segmentBuilder::setDestination);
                    mapValue(() -> segment.getDeparture() != null ? segment.getDeparture().getAt() : null, segmentBuilder::setDepartureTime);
                    mapValue(() -> segment.getArrival() != null ? segment.getArrival().getAt() : null, segmentBuilder::setArrivalTime);
                    mapValue(segment::getCarrierCode, segmentBuilder::setCarrier);
                    mapValue(segment::getNumber, segmentBuilder::setFlightNumber);

                    itineraryBuilder.addSegments(segmentBuilder.build());
                }

                flightBuilder.addItineraries(itineraryBuilder.build());
            }

            responseBuilder.addFlights(flightBuilder.build());
        }

        return responseBuilder.build();
    }

    private Flight transformItineraryToFlight(FlightOfferSearch.Itinerary itinerary, String provider, String providerFlightId) {
        Flight.Builder flightBuilder = Flight.newBuilder();
        mapValue(() -> provider, flightBuilder::setProvider);
        mapValue(() -> providerFlightId, flightBuilder::setProviderFlightId);

        // Each itinerary is a leg in our proto
        FlightLeg.Builder legBuilder = FlightLeg.newBuilder();

        int totalLegDuration = 0;
        for (SearchSegment segment : itinerary.getSegments()) {
            com.dbh.proto.FlightSegment.Builder segmentBuilder = com.dbh.proto.FlightSegment.newBuilder();

            // Map carrier codes and flight number
            mapValue(() -> segment.getOperating() != null ? segment.getOperating().getCarrierCode() : null, segmentBuilder::setOperatingCarrierCode);
            mapValue(segment::getCarrierCode, segmentBuilder::setMarketingCarrierCode);
            mapValue(segment::getNumber, segmentBuilder::setFlightNumber);

            // Map locations
            Location.Builder depLoc = Location.newBuilder();
            mapValue(() -> segment.getDeparture() != null ? segment.getDeparture().getIataCode() : null, depLoc::setAirportCode);
            Location.Builder arrLoc = Location.newBuilder();
            mapValue(() -> segment.getArrival() != null ? segment.getArrival().getIataCode() : null, arrLoc::setAirportCode);
            segmentBuilder.setDepartureLocation(depLoc);
            segmentBuilder.setArrivalLocation(arrLoc);

            // Map times (convert ISO8601 string to protobuf Timestamp)
            mapValue(() -> segment.getDeparture() != null ? parseIsoToTimestamp(segment.getDeparture().getAt()) : null, segmentBuilder::setDepartureTime);
            mapValue(() -> segment.getArrival() != null ? parseIsoToTimestamp(segment.getArrival().getAt()) : null, segmentBuilder::setArrivalTime);

            // Aircraft code
            mapValue(() -> segment.getAircraft() != null ? segment.getAircraft().getCode() : null, segmentBuilder::setAircraftCode);

            // Duration (PTxxHxxM format to minutes)
            mapValue(() -> segment.getDuration() != null ? parseIsoDurationToMinutes(segment.getDuration()) : null, segmentBuilder::setDurationMinutes);
            if (segment.getDuration() != null) {
                totalLegDuration += parseIsoDurationToMinutes(segment.getDuration());
            }

            legBuilder.addSegments(segmentBuilder.build());
        }
        legBuilder.setTotalDurationMinutes(totalLegDuration);
        flightBuilder.addLegs(legBuilder.build());
        flightBuilder.setTotalDurationMinutes(totalLegDuration);

        return flightBuilder.build();
    }

    // Helper: Convert ISO8601 date-time string to protobuf Timestamp
    private Timestamp parseIsoToTimestamp(String isoDateTime) {
        java.time.Instant instant = java.time.OffsetDateTime.parse(isoDateTime).toInstant();
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    // Helper: Convert ISO8601 duration (e.g., PT2H30M) to minutes
    private int parseIsoDurationToMinutes(String isoDuration) {
        java.time.Duration duration = java.time.Duration.parse(isoDuration);
        return (int) duration.toMinutes();
    }

    /**
     * Generic helper to copy a property from a source getter to a target setter.
     */
    private <T> void mapValue(Supplier<T> getter, Consumer<T> setter) {
        Optional.ofNullable(getter.get()).ifPresent(setter);
    }

    /**
     * Converts an Amadeus AirportInfo object to a com.dbh.proto.Location proto using generic mapping.
     */
    private com.dbh.proto.Location airportInfoToLocation(com.amadeus.resources.AirportInfo airportInfo) {
        com.dbh.proto.Location.Builder builder = com.dbh.proto.Location.newBuilder();
        if (airportInfo == null) {
            return builder.build();
        }
        mapValue(airportInfo::getIataCode, builder::setAirportCode);
        mapValue(airportInfo::getCityCode, builder::setCityCode);
        mapValue(airportInfo::getCityName, builder::setCityName);
        mapValue(airportInfo::getCountryCode, builder::setCountryCode);
        mapValue(airportInfo::getCountryName, builder::setCountryName);
        return builder.build();
    }
}
