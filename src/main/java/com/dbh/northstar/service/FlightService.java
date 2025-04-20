package com.dbh.northstar.service;

import com.dbh.northstar.service.provider.amadeus.AmadeusProvider;
import com.dbh.proto.FlightSearchRequest;
import com.dbh.proto.FlightSearchResponse;
import com.dbh.proto.FlightServiceGrpc;
import io.grpc.stub.StreamObserver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class FlightService extends FlightServiceGrpc.FlightServiceImplBase {

    @Value("${flight-search.providers}")
    private List<Map<String, String>> providers;

    private final AmadeusProvider amadeusProvider;

    public FlightService(AmadeusProvider amadeusProvider) {
        this.amadeusProvider = amadeusProvider;
    }

    @Override
    public void flightSearch(FlightSearchRequest request, StreamObserver<FlightSearchResponse> responseObserver) {
        FlightSearchResponse.Builder responseBuilder = FlightSearchResponse.newBuilder();

        for (Map<String, String> provider : providers) {
            String providerName = provider.get("name");

            if ("Amadeus".equals(providerName)) {
                try {
                    FlightSearchResponse amadeusResponse = amadeusProvider.searchFlights(request);
                    responseBuilder.mergeFrom(amadeusResponse);
                } catch (Exception e) {
                    e.printStackTrace();
                    responseObserver.onError(e);
                    return;
                }
            }
            // Placeholder logic for handling other providers
            else if ("AirIndiaNDC".equals(providerName)) {
                // responseBuilder.addResults("AirIndiaNDC placeholder result");
            }
        }

        responseObserver.onNext(responseBuilder.build());
        responseObserver.onCompleted();
    }
}
