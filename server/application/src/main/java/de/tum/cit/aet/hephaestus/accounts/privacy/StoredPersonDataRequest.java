package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** Accounts owns the request and its administrator. The engine owns its transitions. */
@Entity(name = "PersonDataRequest")
@Table(name = "person_data_request", indexes = @Index(name = "idx_person_data_request_state", columnList = "state"))
public class StoredPersonDataRequest extends PersonDataRequest {}
