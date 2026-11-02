package com.commercecore.catalog.api;

import com.commercecore.catalog.application.ShoppingAssistantService;
import com.commercecore.catalog.application.ShoppingConversation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ShoppingAssistantController {
    private final ShoppingAssistantService assistant;

    public ShoppingAssistantController(ShoppingAssistantService assistant) { this.assistant = assistant; }

    public record Message(@NotBlank @Size(max = 1000) String message, ShoppingConversation context) {
        @Override
        public String toString() { return "Message[redacted]"; }
    }

    @PostMapping("/api/v1/catalog-assistant/messages")
    public ResponseEntity<ShoppingAssistantService.Reply> message(@Valid @RequestBody Message request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(assistant.respond(request.message(), request.context()));
    }
}
