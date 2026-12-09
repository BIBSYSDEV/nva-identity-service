package no.unit.nva.customer.service;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import no.unit.nva.customer.exception.InputException;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.customer.model.channelclaim.ChannelClaimDto;
import no.unit.nva.customer.model.channelclaim.ChannelClaimWithClaimer;
import no.unit.nva.customer.model.interfaces.DoiAgent;
import nva.commons.apigateway.exceptions.BadRequestException;
import nva.commons.apigateway.exceptions.ConflictException;
import nva.commons.apigateway.exceptions.NotFoundException;

public interface CustomerService {

  CustomerDto getCustomer(URI id) throws NotFoundException;

  CustomerDto getCustomer(UUID identifier) throws NotFoundException;

  CustomerDto getCustomerByOrgDomain(String orgDomain) throws NotFoundException;

  List<CustomerDto> getCustomers();

  CustomerDto createCustomer(CustomerDto customer) throws NotFoundException, ConflictException;

  CustomerDto updateCustomer(UUID identifier, CustomerDto customer)
      throws InputException, NotFoundException, ConflictException;

  void updateDoiAgent(UUID identifier, DoiAgent doiAgent) throws NotFoundException;

  CustomerDto getCustomerByCristinId(URI cristinId) throws NotFoundException;

  List<CustomerDto> refreshCustomers();

  void createChannelClaim(UUID customerIdentifier, ChannelClaimDto channelClaim)
      throws NotFoundException, BadRequestException, ConflictException;

  Collection<ChannelClaimWithClaimer> getChannelClaims();

  Collection<ChannelClaimWithClaimer> getChannelClaimsForCustomer(URI cristinId);

  Optional<ChannelClaimWithClaimer> getChannelClaim(UUID identifier);

  void deleteChannelClaim(UUID identifier) throws NotFoundException;
}
