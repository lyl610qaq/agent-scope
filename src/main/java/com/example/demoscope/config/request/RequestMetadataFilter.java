package com.example.demoscope.config.request;

import com.example.demoscope.common.request.RequestMetadataContextHolder;
import com.example.demoscope.domain.request.RequestMetadata;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public final class RequestMetadataFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String REQUEST_ID_ATTRIBUTE =
            RequestMetadataFilter.class.getName() + ".requestId";

    private final Clock clock;

    public RequestMetadataFilter(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        RequestMetadata metadata = RequestMetadata.create(clock);
        request.setAttribute(REQUEST_ID_ATTRIBUTE, metadata.requestId());
        response.setHeader(REQUEST_ID_HEADER, metadata.requestId());
        try {
            RequestMetadataContextHolder.callWithContext(metadata, () -> {
                try {
                    filterChain.doFilter(request, response);
                    return null;
                } catch (ServletException | IOException exception) {
                    throw new FilterChainInvocationException(exception);
                }
            });
        } catch (FilterChainInvocationException exception) {
            if (exception.getCause() instanceof ServletException servletException) {
                throw servletException;
            }
            throw (IOException) exception.getCause();
        }
    }

    private static final class FilterChainInvocationException
            extends RuntimeException {

        private FilterChainInvocationException(Exception cause) {
            super(cause);
        }
    }
}
